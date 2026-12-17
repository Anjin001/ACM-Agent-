const { spawn, execFile } = require('child_process')
const fs = require('fs')
const os = require('os')
const path = require('path')
const { maxSamples } = require('./runner-limits.json')

const RUN_ROOT = path.join(os.tmpdir(), 'xunlian-runner')
const MAX_OUTPUT_BYTES = 128 * 1024
let cppCommand = 'g++'

// On some Windows installations the g++ on PATH can print its version but cannot
// create temporary files. Retry only that toolchain failure, never a source error.
function cppEnvironment(compiler, cwd) {
  const env = { ...process.env, TMPDIR: cwd, TMP: cwd, TEMP: cwd }
  if (path.isAbsolute(compiler)) {
    const key = Object.keys(env).find(k => k.toLowerCase() === 'path') || 'PATH'
    env[key] = path.dirname(compiler) + path.delimiter + (env[key] || '')
  }
  return env
}

async function compileCpp(src, dest, cwd) {
  const args = ['-std=gnu++20', '-O2', '-pipe', src, '-o', dest]
  const build = cmd => runProcess(cmd, args, { cwd, timeoutMs: 15000, compiler: cmd })
  const primary = cppCommand
  const first = await build(primary)
  if (process.platform !== 'win32' || primary !== 'g++' || first.timedOut || first.exitCode !== 3 ||
      !/^Cannot create temporary file in [^\r\n]+: Permission denied/i.test(first.stderr)) return first
  const drive = path.parse(process.env.SystemRoot || 'C:\\Windows').root
  const installed = path.join(drive, 'mingw', 'mingw64', 'bin', 'g++.exe')
  if (!fs.existsSync(installed)) return first
  const retry = await build(installed)
  if (retry.exitCode === 0 && !retry.timedOut) cppCommand = installed
  return retry
}

function probeCommand(cmd, args) {
  return new Promise((resolve) => {
    execFile(cmd, args, { timeout: 3000, windowsHide: true }, (err, stdout, stderr) => {
      if (err) {
        resolve({ available: false, command: cmd, version: '' })
        return
      }
      const line = String(stdout || stderr || '')
        .split(/\r?\n/)
        .map((s) => s.trim())
        .find(Boolean)
      resolve({ available: true, command: cmd, version: line || 'ready' })
    })
  })
}

async function detectToolchains() {
  const cpp = await probeCommand(cppCommand, ['--version'])
  let python = await probeCommand('py', ['-3', '--version'])
  let pythonArgs = ['-3']
  if (!python.available) {
    python = await probeCommand('python', ['--version'])
    pythonArgs = []
  }

  const javaExe = process.env.XUNLIAN_JAVA_EXE || 'java'
  const javacExe =
    process.env.XUNLIAN_JAVA_EXE && process.env.XUNLIAN_JAVA_EXE.toLowerCase().endsWith('java.exe')
      ? process.env.XUNLIAN_JAVA_EXE.replace(/java\.exe$/i, 'javac.exe')
      : 'javac'
  const java = await probeCommand(javacExe, ['-version'])

  return {
    cpp: { ...cpp, label: 'C++20 (g++)' },
    python: { ...python, args: pythonArgs, label: 'Python 3' },
    java: {
      ...java,
      javaCommand: javaExe,
      javacCommand: javacExe,
      label: 'Java (javac)',
    },
  }
}

function normalizeOutput(text) {
  return String(text || '')
    .replace(/\r\n/g, '\n')
    .split('\n')
    .map((line) => line.replace(/[ \t]+$/g, ''))
    .join('\n')
    .trimEnd()
}

function runProcess(command, args, { cwd, input = '', timeoutMs = 2000, compiler }) {
  return new Promise((resolve) => {
    const startNs = process.hrtime.bigint()
    let stdout = ''
    let stderr = ''
    let stdoutTrunc = false
    let stderrTrunc = false
    let timedOut = false
    let finished = false

    const child = spawn(command, args, {
      cwd,
      env: compiler ? cppEnvironment(compiler, cwd) : process.env,
      windowsHide: true,
      stdio: ['pipe', 'pipe', 'pipe'],
    })

    const timer = setTimeout(() => {
      timedOut = true
      try {
        child.kill('SIGKILL')
      } catch {
        try {
          child.kill()
        } catch {
          // ignore
        }
      }
    }, timeoutMs)

    child.stdout.on('data', (chunk) => {
      if (stdout.length < MAX_OUTPUT_BYTES) {
        stdout += chunk.toString('utf8')
      } else {
        stdoutTrunc = true
      }
    })

    child.stderr.on('data', (chunk) => {
      if (stderr.length < MAX_OUTPUT_BYTES) {
        stderr += chunk.toString('utf8')
      } else {
        stderrTrunc = true
      }
    })

    child.on('error', (err) => {
      if (finished) return
      finished = true
      clearTimeout(timer)
      const elapsedMs = Number(process.hrtime.bigint() - startNs) / 1e6
      resolve({
        exitCode: -1,
        stdout,
        stderr: err.message || String(err),
        timedOut: false,
        elapsedMs: Math.round(elapsedMs),
      })
    })

    child.on('close', (code) => {
      if (finished) return
      finished = true
      clearTimeout(timer)
      const elapsedMs = Number(process.hrtime.bigint() - startNs) / 1e6
      resolve({
        exitCode: typeof code === 'number' ? code : -1,
        stdout: stdoutTrunc ? stdout + '\n... [输出过长已截断]' : stdout,
        stderr: stderrTrunc ? stderr + '\n... [错误输出已截断]' : stderr,
        timedOut,
        elapsedMs: Math.round(elapsedMs),
      })
    })

    try {
      if (input) child.stdin.write(input)
      child.stdin.end()
    } catch {
      // ignore closed stdin
    }
  })
}

async function runSamples({ language = 'cpp', code = '', tests = [], timeLimitMs = 2000 }) {
  const safeLimit = Math.min(Math.max(Number(timeLimitMs) || 2000, 400), 6000)
  const cleanTests = Array.isArray(tests) ? tests : []
  if (cleanTests.length > maxSamples) {
    return { ok: false, stage: 'validate', message: `一次最多运行 ${maxSamples} 组样例，当前有 ${cleanTests.length} 组，请分批运行。`, results: [] }
  }
  if (!code || !code.trim()) {
    return { ok: false, stage: 'validate', message: '请先输入或载入要运行的代码。', results: [] }
  }
  if (!cleanTests.length) {
    return { ok: false, stage: 'validate', message: '请至少添加 1 组测试样例。', results: [] }
  }

  fs.mkdirSync(RUN_ROOT, { recursive: true })
  const workDir = fs.mkdtempSync(path.join(RUN_ROOT, 'run-'))
  const toolchains = await detectToolchains()

  try {
    let execCmd = ''
    let execArgs = []
    let compileMs = 0

    if (language === 'cpp') {
      if (!toolchains.cpp.available) {
        return {
          ok: false,
          stage: 'toolchain',
          message: '本机未检测到 g++，请安装 MinGW / CLion 工具链或切换到 Python 3 运行。',
          results: [],
        }
      }
      const srcPath = path.join(workDir, 'main.cpp')
      const outPath = path.join(workDir, process.platform === 'win32' ? 'main.exe' : 'main')
      fs.writeFileSync(srcPath, code, 'utf8')
      const comp = await compileCpp(srcPath, outPath, workDir)
      compileMs = comp.elapsedMs
      if (comp.timedOut || comp.exitCode !== 0) {
        return {
          ok: false,
          stage: 'compile',
          compileMs,
          compilerError: (comp.stderr || comp.stdout || '编译失败').trim(),
          message: comp.timedOut ? '编译超时' : '编译失败 (CE)',
          results: [],
        }
      }
      execCmd = outPath
      execArgs = []
    } else if (language === 'python') {
      if (!toolchains.python.available) {
        return {
          ok: false,
          stage: 'toolchain',
          message: '本机未检测到 Python 3。',
          results: [],
        }
      }
      const srcPath = path.join(workDir, 'main.py')
      fs.writeFileSync(srcPath, code, 'utf8')
      execCmd = toolchains.python.command
      execArgs = [...toolchains.python.args, srcPath]
    } else if (language === 'java') {
      if (!toolchains.java.available) {
        return {
          ok: false,
          stage: 'toolchain',
          message: '本机未检测到 javac。',
          results: [],
        }
      }
      const srcPath = path.join(workDir, 'Main.java')
      fs.writeFileSync(srcPath, code, 'utf8')
      const comp = await runProcess(toolchains.java.javacCommand, ['-encoding', 'UTF-8', srcPath], {
        cwd: workDir,
        timeoutMs: 15000,
      })
      compileMs = comp.elapsedMs
      if (comp.timedOut || comp.exitCode !== 0) {
        return {
          ok: false,
          stage: 'compile',
          compileMs,
          compilerError: (comp.stderr || comp.stdout || 'Java 编译失败').trim(),
          message: '编译失败 (CE)',
          results: [],
        }
      }
      execCmd = toolchains.java.javaCommand
      execArgs = ['-cp', workDir, 'Main']
    } else {
      return { ok: false, stage: 'validate', message: `暂不支持语言: ${language}`, results: [] }
    }

    const results = []
    let passedCount = 0
    for (let i = 0; i < cleanTests.length; i++) {
      const sample = cleanTests[i] || {}
      const input = String(sample.input ?? '')
      const expected = String(sample.expected ?? sample.output ?? '')
      const res = await runProcess(execCmd, execArgs, {
        cwd: workDir,
        input,
        compiler: language === 'cpp' ? cppCommand : undefined,
        timeoutMs: safeLimit,
      })

      let verdict = 'AC'
      if (res.timedOut) {
        verdict = 'TLE'
      } else if (res.exitCode !== 0) {
        verdict = 'RE'
      } else if (expected.trim() === '') {
        verdict = 'DONE'
      } else if (normalizeOutput(res.stdout) !== normalizeOutput(expected)) {
        verdict = 'WA'
      }

      if (verdict === 'AC') passedCount++
      results.push({
        index: i + 1,
        verdict,
        elapsedMs: res.elapsedMs,
        exitCode: res.exitCode,
        actual: res.stdout,
        expected,
        stderr: res.stderr,
      })
    }

    const uncheckedCount = results.filter(r => r.verdict === 'DONE').length
    const allPassed = results.length > 0 && passedCount === results.length
    return {
      ok: true,
      stage: 'done',
      compileMs,
      allPassed,
      passedCount,
      uncheckedCount,
      totalCount: results.length,
      message: allPassed
        ? `全部 ${results.length} 组样例通过！`
        : `通过 ${passedCount}/${results.length} 组样例` +
          (uncheckedCount ? `，${uncheckedCount} 组未填写预期输出，结果未核对` : ''),
      results,
    }
  } finally {
    try {
      fs.rmSync(workDir, { recursive: true, force: true })
    } catch {
      // ignore temp cleanup failure on Windows handle lag
    }
  }
}

async function compileOrPrepare(role, language, code, workDir, toolchains) {
  if (language === 'cpp') {
    if (!toolchains.cpp.available) {
      return { ok: false, stage: 'toolchain', role, message: '本机未检测到 g++，请安装 MinGW / CLion 工具链或切换到 Python 3。' }
    }
    const srcPath = path.join(workDir, `${role}.cpp`)
    const outPath = path.join(workDir, process.platform === 'win32' ? `${role}.exe` : role)
    fs.writeFileSync(srcPath, code, 'utf8')
    const comp = await compileCpp(srcPath, outPath, workDir)
    if (comp.timedOut || comp.exitCode !== 0) {
      return {
        ok: false,
        stage: 'compile',
        role,
        compileMs: comp.elapsedMs,
        compilerError: (comp.stderr || comp.stdout || '编译失败').trim(),
        message: comp.timedOut ? `${role} 编译超时` : `${role} 编译失败 (CE)`,
      }
    }
    return { ok: true, cmd: outPath, args: [], compileMs: comp.elapsedMs }
  }

  if (language === 'python') {
    if (!toolchains.python.available) {
      return { ok: false, stage: 'toolchain', role, message: '本机未检测到 Python 3。' }
    }
    const srcPath = path.join(workDir, `${role}.py`)
    fs.writeFileSync(srcPath, code, 'utf8')
    return { ok: true, cmd: toolchains.python.command, args: [...toolchains.python.args, srcPath], compileMs: 0 }
  }

  return { ok: false, stage: 'validate', role, message: `暴力对拍暂仅支持 C++20 / Python 3（收到: ${language}）` }
}

async function runStressTest({
  language = 'cpp',
  generatorCode = '',
  bruteCode = '',
  solutionCode = '',
  rounds = 50,
  timeLimitMs = 1500,
}) {
  const safeRounds = Math.min(Math.max(Number(rounds) || 50, 1), 200)
  const safeLimit = Math.min(Math.max(Number(timeLimitMs) || 1500, 300), 5000)

  if (!generatorCode.trim() || !bruteCode.trim() || !solutionCode.trim()) {
    return {
      ok: false,
      stage: 'validate',
      message: '请完整填写随机生成器、暴力标程与待测正解三段代码。',
      executedRounds: 0,
      passedRounds: 0,
      totalRounds: safeRounds,
    }
  }

  fs.mkdirSync(RUN_ROOT, { recursive: true })
  const workDir = fs.mkdtempSync(path.join(RUN_ROOT, 'stress-'))
  const toolchains = await detectToolchains()

  try {
    const roleNames = { gen: '数据生成器 (gen)', brute: '暴力标程 (std)', sol: '待测正解 (sol)' }
    const [genBin, bruteBin, solBin] = await Promise.all([
      compileOrPrepare('gen', language, generatorCode, workDir, toolchains),
      compileOrPrepare('brute', language, bruteCode, workDir, toolchains),
      compileOrPrepare('sol', language, solutionCode, workDir, toolchains),
    ])

    for (const bin of [genBin, bruteBin, solBin]) {
      if (!bin.ok) {
        return {
          ok: false,
          stage: bin.stage,
          failedRole: bin.role,
          compilerError: bin.compilerError || '',
          message: `${roleNames[bin.role] || bin.role}：${bin.message}`,
          executedRounds: 0,
          passedRounds: 0,
          totalRounds: safeRounds,
        }
      }
    }

    const compileMs = (genBin.compileMs || 0) + (bruteBin.compileMs || 0) + (solBin.compileMs || 0)
    let passedRounds = 0
    let maxElapsedMs = 0
    let sumElapsedMs = 0

    for (let round = 1; round <= safeRounds; round++) {
      const seedStr = String(round)
      const genRes = await runProcess(genBin.cmd, [...genBin.args, seedStr], {
        compiler: language === 'cpp' ? cppCommand : undefined,
        cwd: workDir,
        input: `${seedStr}\n`,
        timeoutMs: 2500,
      })
      if (genRes.timedOut || genRes.exitCode !== 0) {
        return {
          ok: false,
          stage: 'generator',
          compileMs,
          executedRounds: round,
          passedRounds,
          totalRounds: safeRounds,
          message: `第 ${round} 组数据生成器运行失败 (${genRes.timedOut ? 'TLE' : 'RE'})`,
          compilerError: (genRes.stderr || genRes.stdout || '').trim(),
        }
      }

      const inputData = genRes.stdout
      const bruteRes = await runProcess(bruteBin.cmd, bruteBin.args, {
        compiler: language === 'cpp' ? cppCommand : undefined,
        cwd: workDir,
        input: inputData,
        timeoutMs: Math.max(safeLimit, 3000),
      })
      if (bruteRes.timedOut || bruteRes.exitCode !== 0) {
        return {
          ok: false,
          stage: 'brute',
          compileMs,
          executedRounds: round,
          passedRounds,
          totalRounds: safeRounds,
          message: `第 ${round} 组暴力标程运行异常 (${bruteRes.timedOut ? 'TLE' : 'RE'})`,
          compilerError: (bruteRes.stderr || '').trim(),
          hackCase: {
            round,
            verdict: bruteRes.timedOut ? 'TLE' : 'RE',
            input: inputData,
            expected: '',
            actual: bruteRes.stdout,
            stderr: bruteRes.stderr,
            elapsedMs: bruteRes.elapsedMs,
          },
        }
      }

      const solRes = await runProcess(solBin.cmd, solBin.args, {
        compiler: language === 'cpp' ? cppCommand : undefined,
        cwd: workDir,
        input: inputData,
        timeoutMs: safeLimit,
      })
      if (solRes.elapsedMs > maxElapsedMs) maxElapsedMs = solRes.elapsedMs
      sumElapsedMs += solRes.elapsedMs

      let verdict = 'AC'
      if (solRes.timedOut) verdict = 'TLE'
      else if (solRes.exitCode !== 0) verdict = 'RE'
      else if (normalizeOutput(solRes.stdout) !== normalizeOutput(bruteRes.stdout)) verdict = 'WA'

      if (verdict !== 'AC') {
        return {
          ok: true,
          stage: 'hacked',
          allPassed: false,
          compileMs,
          executedRounds: round,
          passedRounds,
          totalRounds: safeRounds,
          maxElapsedMs,
          avgElapsedMs: Math.round(sumElapsedMs / round),
          message: `第 ${round} 组抓到 Hack 反例 (${verdict})！`,
          hackCase: {
            round,
            verdict,
            input: inputData,
            expected: bruteRes.stdout,
            actual: solRes.stdout,
            stderr: solRes.stderr,
            elapsedMs: solRes.elapsedMs,
          },
        }
      }

      passedRounds++
    }

    return {
      ok: true,
      stage: 'done',
      allPassed: true,
      compileMs,
      executedRounds: safeRounds,
      passedRounds,
      totalRounds: safeRounds,
      maxElapsedMs,
      avgElapsedMs: Math.round(sumElapsedMs / safeRounds),
      message: `随机对拍 ${safeRounds}/${safeRounds} 组零反例全通过！`,
      hackCase: null,
    }
  } finally {
    try {
      fs.rmSync(workDir, { recursive: true, force: true })
    } catch {
      // ignore temp cleanup failure on Windows handle lag
    }
  }
}

module.exports = {
  detectToolchains,
  runSamples,
  runStressTest,
}
