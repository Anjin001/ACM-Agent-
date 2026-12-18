const { randomUUID } = require('node:crypto')
const OJ_PARTITION = 'persist:xunlian-oj'

function parseCfCode(code = '') {
  const m = String(code || '').trim().toUpperCase().match(/^(\d+)([A-Z]\d?)$/)
  if (!m) return null
  return { contestId: Number(m[1]), index: m[2] }
}

function buildSubmitUrl(problem) {
  const platform = String(problem?.platform || 'CF').toUpperCase()
  const code = String(problem?.code || '').trim().toUpperCase()
  if (platform === 'LG') {
    return `https://www.luogu.com.cn/problem/${encodeURIComponent(code)}#submit`
  }
  const cf = parseCfCode(code)
  if (cf) {
    if (cf.contestId >= 100000) {
      return `https://codeforces.com/gym/${cf.contestId}/submit`
    }
    return `https://codeforces.com/problemset/submit/${cf.contestId}/${cf.index}`
  }
  return problem?.url || 'https://codeforces.com/problemset/submit'
}

function bannerScript(title, subtitle, tone = 'info') {
  const colors = {
    info: { bg: '#0f172a', border: '#38bdf8', badge: '#0ea5e9', text: '#f8fafc' },
    success: { bg: '#052e16', border: '#22c55e', badge: '#16a34a', text: '#ecfdf5' },
    warn: { bg: '#451a03', border: '#f59e0b', badge: '#d97706', text: '#fffbeb' },
  }
  const c = colors[tone] || colors.info
  return `
    (() => {
      try {
        const id = '__xunlian_oj_banner';
        let bar = document.getElementById(id);
        if (!bar) {
          bar = document.createElement('div');
          bar.id = id;
          bar.style.cssText = 'position:fixed;bottom:14px;right:16px;z-index:2147483647;max-width:420px;padding:10px 14px;border-radius:12px;font-family:"Microsoft YaHei UI","Segoe UI",sans-serif;box-shadow:0 12px 30px rgba(15,23,42,.38);display:flex;align-items:flex-start;gap:10px;line-height:1.45;pointer-events:auto;';
          document.body && document.body.appendChild(bar);
        }
        bar.style.background = ${JSON.stringify(c.bg)};
        bar.style.border = '1.5px solid ' + ${JSON.stringify(c.border)};
        bar.style.color = ${JSON.stringify(c.text)};
        bar.innerHTML =
          '<span style="flex-shrink:0;padding:2px 8px;border-radius:99px;font-size:11px;font-weight:700;background:' + ${JSON.stringify(c.badge)} + ';color:#fff;">毛怪助交</span>' +
          '<div style="font-size:12.5px;min-width:0;word-break:break-word;"><div style="font-weight:700;margin-bottom:2px;">' + ${JSON.stringify(title)} + '</div>' +
          '<div style="opacity:.9;font-size:11.5px;">' + ${JSON.stringify(subtitle)} + '</div></div>' +
          '<button id="__xunlian_oj_close" title="关闭提示条" style="margin-left:auto;flex-shrink:0;border:0;background:transparent;color:inherit;opacity:.75;cursor:pointer;font-size:14px;padding:0 2px;">✕</button>';
        const btn = document.getElementById('__xunlian_oj_close');
        if (btn) btn.onclick = () => bar.remove();
      } catch {}
    })();
  `
}

// This function runs inside the page. Keep the expected source in a short-lived
// closure, never in a DOM attribute. A re-render must not authorize a new form.
function prepareSubmit(button, id, language, option, source, verifyEditor) {
  const normalize = text => text.replace(/\r\n?/g, '\n')
  const expected = normalize(source)
  const value = option.value
  const label = option.text
  const form = button.form
  const action = form?.action
  const buttonAction = button.formAction
  const method = button.formMethod || form?.method
  button.dataset.xunlianSubmit = id
  button[Symbol.for('xunlian.verifySubmit')] = () => {
    if (button.form !== form || form?.action !== action || button.formAction !== buttonAction ||
        (button.formMethod || form?.method) !== method || language.isConnected === false ||
        language.disabled || option.disabled || option.text !== label || option.value !== value ||
        language.value !== value || !Array.from(language.options).includes(option)) return false
    return verifyEditor(text => typeof text === 'string' && normalize(text) === expected)
  }
}

function judgePage(url, platform) {
  try {
    const page = new URL(url)
    if (page.origin === (platform === 'LG' ? 'https://www.luogu.com.cn' : 'https://codeforces.com')) return page
  } catch { /* An intermediate navigation need not have a URL. */ }
  return null
}

function createOjSubmitter({ iconPath, backendApi, onStatus, onVerdict, isCheckCurrent, runtime = require('electron') } = {}) {
  const { BrowserWindow, clipboard } = runtime
  let ojWin = null
  let activeJob = null
  let pollTimer = null
  let luoguWatchTimer = null
  let cfDomWatchTimer = null
  let submitGuardTimer = null
  let pendingClickTimer = null

  function isCurrent(job) {
    return !!job && job === activeJob && !job.completed
  }

  function currentPage(job, url) {
    return isCurrent(job) && ojWin && !ojWin.isDestroyed() && ojWin.webContents.getURL() === url
  }

  function clearWatchers() {
    clearTimeout(pendingClickTimer)
    pendingClickTimer = null
    clearInterval(pollTimer)
    clearInterval(luoguWatchTimer)
    clearInterval(cfDomWatchTimer)
    clearTimeout(submitGuardTimer)
    pollTimer = null
    luoguWatchTimer = null
    cfDomWatchTimer = null
    submitGuardTimer = null
  }

  function revealWindow(title) {
    if (!ojWin || ojWin.isDestroyed()) return
    if (title) ojWin.setTitle(title)
    if (ojWin.isMinimized()) ojWin.restore()
    ojWin.show()
    ojWin.focus()
  }

  // Keep the delay in Electron so a new job, logout or close can cancel it.
  function scheduleSubmitClick(job, url, delay) {
    clearTimeout(pendingClickTimer)
    pendingClickTimer = setTimeout(async () => {
      if (!currentPage(job, url) || job.submitted) return
      if (isCheckCurrent && !isCheckCurrent(job.problem.checkId)) {
        job.completed = true
        clearWatchers()
        emitStatus({ phase: 'error', platform: job.platform, problem: job.problem,
          text: '本地解法或题目已经变化，已取消自动提交。请重新评测。' })
        return
      }
      try {
        const clicked = await ojWin.webContents.executeJavaScript(`
          (() => {
            if (location.href !== ${JSON.stringify(url)}) return false;
            const button = document.querySelector('[data-xunlian-submit="${job.id}"]');
            if (!button) return false;
            const key = Symbol.for('xunlian.verifySubmit');
            const verify = button[key];
            delete button[key];
            delete button.dataset.xunlianSubmit;
            if (!verify || button.disabled || document.querySelector(
              'iframe[src*="turnstile"], iframe[src*="captcha"], .cf-turnstile, .g-recaptcha, .captcha, img[src*="captcha"], input[name*="captcha"], input[placeholder*="验证码"]'
            )) return false;
            try {
              if (!verify()) return false;
            } catch { return false; }
            button.click();
            return true;
          })();
        `)
        if (!clicked && currentPage(job, url) && !job.submitted) {
          clearTimeout(submitGuardTimer)
          revealWindow('请核对提交页')
          emitStatus({ phase: 'ready-to-submit', platform: job.platform, problem: job.problem,
            text: '提交页发生变化，已暂停自动提交。请核对题号、代码、编译器和页面验证。' })
        }
      } catch {
        // Navigation may destroy the page. The submission guard handles a stalled form.
      }
    }, delay)
  }

  function ensureWindow(title = '循练 · OJ 助交窗口', showNow = true) {
    if (ojWin && !ojWin.isDestroyed()) {
      ojWin.setTitle(title)
      if (showNow) revealWindow(title)
      return ojWin
    }

    ojWin = new BrowserWindow({
      width: 1120,
      height: 820,
      minWidth: 860,
      minHeight: 620,
      show: !!showNow,
      title,
      icon: iconPath || undefined,
      autoHideMenuBar: true,
      backgroundColor: '#ffffff',
      webPreferences: {
        partition: OJ_PARTITION,
        contextIsolation: true,
        nodeIntegration: false,
        sandbox: true,
      },
    })

    const win = ojWin
    ojWin.on('closed', () => {
      if (win !== ojWin) return
      ojWin = null
      if (!activeJob?.submitted || activeJob.platform === 'LG') {
        activeJob = null
        clearWatchers()
        return
      }
      clearInterval(luoguWatchTimer)
      clearInterval(cfDomWatchTimer)
      clearTimeout(submitGuardTimer)
      luoguWatchTimer = null
      cfDomWatchTimer = null
      submitGuardTimer = null
    })

    ojWin.webContents.on('did-finish-load', () => {
      if (win === ojWin) void handlePageReady().catch(() => {})
    })

    ojWin.webContents.on('did-navigate', (_e, url) => {
      if (win === ojWin) handleNavigation(url)
    })

    ojWin.webContents.on('did-navigate-in-page', (_e, url) => {
      if (win === ojWin) handleNavigation(url)
    })

    ojWin.webContents.on('did-fail-load', (_e, errorCode, errorDescription, url, isMainFrame) => {
      if (win !== ojWin || !isCurrent(activeJob) || errorCode === -3 || isMainFrame === false) return
      if (url && !judgePage(url, activeJob.platform)) return
      emitStatus({
        phase: 'error',
        platform: activeJob.platform,
        problem: activeJob.problem,
        text: `访问 ${activeJob.platform === 'LG' ? '洛谷' : 'Codeforces'} 失败（${errorDescription || errorCode}），你可以重试或改用「记为本地完成」。`,
      })
    })

    return ojWin
  }

  function openLoginPage(platform = 'CF') {
    activeJob = null
    clearWatchers()
    const isLg = String(platform).toUpperCase() === 'LG'
    const url = isLg ? 'https://www.luogu.com.cn/auth/login' : 'https://codeforces.com/enter'
    const win = ensureWindow(isLg ? '循练 · 预先登录洛谷' : '循练 · 预先登录 Codeforces', true)
    void win.loadURL(url).catch(() => {})
    return { ok: true, platform: isLg ? 'LG' : 'CF', url }
  }

  function showWindow() {
    if (ojWin && !ojWin.isDestroyed()) {
      revealWindow()
      return { ok: true }
    }
    return { ok: false, error: '当前没有打开的 OJ 窗口' }
  }

  function emitStatus(payload) {
    if (typeof onStatus === 'function') onStatus(payload)
  }

  function emitVerdict(job, payload) {
    // The API and the browser can finish on the same tick or after a new submission.
    if (!isCurrent(job)) return
    job.completed = true
    clearWatchers()
    if (typeof onVerdict === 'function') onVerdict({
      ...payload, problem: job.problem, taskId: job.taskId,
    }, job.localCheck)
  }

  async function openSubmit({ problem, code, handle = '', taskId = '', silent = true, localCheck = null }) {
    if (!problem || !code) {
      return { ok: false, error: '缺少题目或 C++ 代码' }
    }
    const platform = String(problem.platform || 'CF').toUpperCase()
    if ((platform !== 'CF' && platform !== 'LG') || !problem.code || (platform === 'CF' && !parseCfCode(problem.code))) {
      return { ok: false, error: '无法确认原站题号，请从训练计划重新打开题目。' }
    }
    if (isCurrent(activeJob) && activeJob.submitted && activeJob.problem.id === problem.id &&
        activeJob.taskId === taskId && activeJob.code === code) {
      return { ok: false, error: '这份代码已经提交，正在等待原站判题，请勿重复提交。' }
    }
    const targetUrl = buildSubmitUrl(problem)
    clearWatchers()
    try {
      clipboard.writeText(code)
    } catch {
      // ignore clipboard error
    }

    activeJob = {
      id: randomUUID(),
      platform,
      problem: { ...problem },
      taskId: taskId || '',
      localCheck,
      code,
      handle: String(handle || '').trim(),
      hasBoundHandle: !!String(handle || '').trim(),
      targetUrl,
      silent: !!silent,
      startedEpoch: Math.floor(Date.now() / 1000),
      submissionId: null,
      filled: false,
      autoClicked: false,
      submitted: false,
      completed: false,
      returnAfterLogin: false,
    }

    const label = platform === 'LG' ? `洛谷 ${problem.code}` : `Codeforces ${problem.code}`
    const win = ensureWindow(`毛怪助交 · ${label} (${problem.title || ''})`, !silent)
    emitStatus({
      phase: 'submitting',
      platform,
      problem,
      text: silent
        ? `本地全通过！毛怪正在后台静默提交至 ${label}…`
        : `正在打开 ${label} 提交页并自动填充 C++ 代码…`,
    })
    void win.loadURL(targetUrl).catch(() => {})
    return { ok: true, url: targetUrl, platform, silent: !!silent }
  }

  function handleNavigation(url) {
    if (!activeJob || activeJob.completed || !ojWin || ojWin.isDestroyed()) return
    const u = String(url || '')
    const page = judgePage(u, activeJob.platform)
    if (!page) return

    if (activeJob.platform === 'CF') {
      if (activeJob.returnAfterLogin && /codeforces\.com/i.test(u) && !/\/enter/i.test(u)) {
        activeJob.returnAfterLogin = false
        void ojWin.loadURL(activeJob.targetUrl).catch(() => {})
        return
      }
      if (
        activeJob.filled &&
        !activeJob.submitted &&
        /codeforces\.com\/(?:problemset\/status|contest\/\d+\/(?:my|status|submission)|gym\/\d+\/(?:my|status|submission)|submissions\/)/i.test(u)
      ) {
        const cf = parseCfCode(activeJob.problem.code)
        const contest = page.pathname.match(/^\/(?:contest|gym)\/(\d+)\//)
        if (contest && Number(contest[1]) !== cf.contestId) return
        const record = page.pathname.match(/\/submission\/(\d+)\/?$/)
        if (record) activeJob.submissionId = record[1]
        activeJob.submitted = true
        clearTimeout(submitGuardTimer)
        // If this was a silent run and user didn't need to keep the window open, keep it hidden in background
        if (activeJob.silent && ojWin.isVisible()) {
          ojWin.hide()
        }
        emitStatus({
          phase: 'judging',
          platform: 'CF',
          problem: activeJob.problem,
          text: `已成功提交至 Codeforces ${activeJob.problem.code}！毛怪正在实时盯判题进度…`,
        })
        startCfTracking()
      }
      return
    }

    if (activeJob.platform === 'LG') {
      if (activeJob.returnAfterLogin && /luogu\.com\.cn/i.test(u) && !/\/auth\/login/i.test(u)) {
        activeJob.returnAfterLogin = false
        void ojWin.loadURL(activeJob.targetUrl).catch(() => {})
        return
      }
      const recMatch = page.pathname.match(/^\/record\/(\d+)\/?$/)
      if (recMatch && activeJob.filled && !activeJob.submitted) {
        activeJob.submitted = true
        clearTimeout(submitGuardTimer)
        activeJob.luoguRecordId = recMatch[1]
        activeJob.luoguRecordUrl = u
        if (activeJob.silent && ojWin.isVisible()) {
          ojWin.hide()
        }
        emitStatus({
          phase: 'judging',
          platform: 'LG',
          problem: activeJob.problem,
          text: `已成功提交至洛谷 ${activeJob.problem.code}（记录 #${recMatch[1]}）！毛怪正在盯评测结果…`,
        })
        startLuoguRecordTracking(u, recMatch[1])
      }
    }
  }

  async function handlePageReady() {
    if (!activeJob || activeJob.completed || !ojWin || ojWin.isDestroyed()) return
    const url = ojWin.webContents.getURL() || ''
    if (!judgePage(url, activeJob.platform)) return

    if (activeJob.platform === 'CF') {
      await handleCfPageReady(url)
    } else if (activeJob.platform === 'LG') {
      await handleLuoguPageReady(url)
    }
  }

  async function handleCfPageReady(url) {
    const job = activeJob
    if (!currentPage(job, url) || job.submitted) return

    // Need login -> surface window for the user to log in directly
    if (/codeforces\.com\/enter/i.test(url)) {
      job.returnAfterLogin = true
      revealWindow(`请先登录 Codeforces · ${job.problem.code}`)
      await ojWin.webContents.executeJavaScript(
        bannerScript(
          '需要先登录 Codeforces 账号',
          '只需登录这一次（会话会自动保存），登录完毛怪会立刻自动提交你的 C++ 代码！',
          'warn',
        ),
      )
      if (!currentPage(job, url)) return
      emitStatus({
        phase: 'need-login',
        platform: 'CF',
        problem: job.problem,
        text: '检测到 Codeforces 尚未登录，已弹出登录窗口，登录完毛怪会自动继续提交～',
      })
      return
    }

    // Never reuse proof from an earlier page after a redirect or login change.
    job.confirmedHandle = false
    // Grab logged-in CF handle from page header
    try {
      const detectedHandle = await ojWin.webContents.executeJavaScript(`
        (() => {
          const a = document.querySelector('.lang-chooser a[href^="/profile/"]');
          return a ? (a.textContent || '').trim() : '';
        })();
      `)
      if (!currentPage(job, url)) return
      if (detectedHandle && job.handle && detectedHandle.toLowerCase() !== job.handle.toLowerCase()) {
        job.completed = true
        clearWatchers()
        revealWindow('请核对 Codeforces 登录账号')
        emitStatus({
          phase: 'error', platform: 'CF', problem: job.problem,
          text: '原站当前登录账号与循练绑定的 CF 账号不一致。已停止助交，请切换账号后重试。',
        })
        return
      }
      if (detectedHandle) {
        job.handle = detectedHandle
        job.confirmedHandle = true
      }
    } catch {
      // ignore
    }

    if (!currentPage(job, url) || job.submitted) return
    const target = new URL(job.targetUrl)
    const formPage = judgePage(url, 'CF')
    if (formPage?.pathname.replace(/\/$/, '') !== target.pathname) {
      revealWindow('请核对 Codeforces 提交页')
      emitStatus({ phase: 'ready-to-submit', platform: 'CF', problem: job.problem,
        text: '页面已跳转，无法确认题号，已暂停自动填入和提交。请核对原站页面。' })
      return
    }

    // Check if CF returned to submit page with a form validation error (e.g. duplicate code)
    if (job.autoClicked && /codeforces\.com\/.*\/submit/i.test(url)) {
      try {
        const cfErr = await ojWin.webContents.executeJavaScript(`
          (() => {
            const errs = Array.from(document.querySelectorAll('.error, .for__source, .for__submittedProblemCode'))
              .map((e) => (e.textContent || '').trim())
              .filter(Boolean);
            return errs.join('；');
          })();
        `)
        if (!currentPage(job, url)) return
        if (cfErr) {
          clearTimeout(submitGuardTimer)
          job.completed = true
          const friendly = /same code before/i.test(cfErr)
            ? 'Codeforces 拒绝提交：不能重复提交与上次完全相同的代码（改一行注释或代码即可再交）。'
            : `Codeforces 提交表单提示：${cfErr}`
          emitStatus({
            phase: 'error',
            platform: 'CF',
            problem: job.problem,
            text: friendly,
          })
          return
        }
      } catch {
        // ignore
      }
    }

    if (!currentPage(job, url) || job.submitted) return
    // Detect Cloudflare challenge or fill & auto-submit form
    try {
      const probCode = String(job.problem.code || '').toUpperCase()
      const codeStr = job.code
      const allowAutoClick = job.silent && job.hasBoundHandle && job.confirmedHandle && !job.autoClicked
      job.startedEpoch = Math.floor(Date.now() / 1000)
      const res = await ojWin.webContents.executeJavaScript(`
        (() => {
          const code = ${JSON.stringify(codeStr)};
          const probCode = ${JSON.stringify(probCode)};
          const allowAutoClick = ${JSON.stringify(allowAutoClick)};
          const bodyText = (document.body && document.body.innerText) || '';

          if (/just a moment|verify you are human|checking your browser|cloudflare/i.test(bodyText)
              && !document.querySelector('form.submit-form, form.submitForm')) {
            return { status: 'challenge' };
          }

          const form = document.querySelector('form.submit-form, form.submitForm');
          if (!form) return { status: 'no-form' };

          // 1. Ensure problem code is set when editable
          const probInput = form.querySelector('input[name="submittedProblemCode"]');
          const indexInput = form.querySelector('[name="submittedProblemIndex"]');
          const index = probCode.replace(/^[0-9]+/, '');
          if ((probInput?.value && probInput.value.toUpperCase() !== probCode) ||
              (indexInput?.value && indexInput.value.toUpperCase() !== index)) {
            return { status: 'wrong-problem' };
          }
          if (probInput && !probInput.value) {
            probInput.value = probCode;
            probInput.dispatchEvent(new Event('input', { bubbles: true }));
            probInput.dispatchEvent(new Event('change', { bubbles: true }));
          }

          // 2. Select preferred GNU G++20/23/17 compiler
          const langSel = form.querySelector('select[name="programTypeId"]');
          let compiler;
          if (langSel) {
            const opts = Array.from(langSel.options);
            const priorities = [
              /GNU\\s*G\\+\\+20/i,
              /GNU\\s*G\\+\\+23/i,
              /GNU\\s*G\\+\\+17/i,
              /G\\+\\+20/i,
              /G\\+\\+17/i,
              /C\\+\\+20/i,
              /C\\+\\+/i,
            ];
            for (const re of priorities) {
              const hit = opts.find((o) => re.test(o.text));
              if (hit) {
                langSel.value = hit.value;
                compiler = hit;
                langSel.dispatchEvent(new Event('change', { bubbles: true }));
                break;
              }
            }
          }

          // 3. Fill Ace Editor and/or raw textarea
          let filled = false;
          let ace;
          try {
            const editorEl = document.getElementById('editor');
            if (editorEl && window.ace && typeof window.ace.edit === 'function') {
              const ed = window.ace.edit('editor');
              ed.setValue(code, -1);
              ace = ed;
              filled = true;
            }
          } catch {}

          const ta = document.getElementById('sourceCodeTextarea') || form.querySelector('textarea[name="source"]');
          if (ta) {
            ta.value = code;
            ta.dispatchEvent(new Event('input', { bubbles: true }));
            ta.dispatchEvent(new Event('change', { bubbles: true }));
            filled = true;
          }

          // 4. Detect any visible CAPTCHA / Turnstile widget — NEVER bypass; surface window for human
          const hasCaptcha = !!(
            document.querySelector('iframe[src*="turnstile"], iframe[src*="recaptcha"], iframe[src*="hcaptcha"], .cf-turnstile, .g-recaptcha, input[name*="captcha"]')
          );
          const submitBtn = form.querySelector('#singlePageSubmitButton, input[type="submit"], button[type="submit"]');

          const selectedLang = compiler?.text?.trim() || '';
          const matchesProblem = () => (!probInput || probInput.value.toUpperCase() === probCode) &&
            (!indexInput || indexInput.value.toUpperCase() === index) &&
            (probInput || indexInput || location.pathname.endsWith('/' + index));
          if (filled && selectedLang && matchesProblem() && allowAutoClick && !hasCaptcha && submitBtn && !submitBtn.disabled) {
            const prepare = ${prepareSubmit.toString()};
            prepare(submitBtn, ${JSON.stringify(job.id)}, langSel, compiler, code, same => {
              const user = document.querySelector('.lang-chooser a[href^="/profile/"]');
              const expectedUser = ${JSON.stringify(job.handle.toLowerCase())};
              return user?.textContent?.trim().toLowerCase() === expectedUser &&
                user.pathname.toLowerCase() === '/profile/' + expectedUser &&
                document.querySelector('form.submit-form, form.submitForm') === form &&
                form.querySelector('input[name="submittedProblemCode"]') === probInput &&
                form.querySelector('[name="submittedProblemIndex"]') === indexInput &&
                matchesProblem() && (!ace || (window.ace.edit('editor') === ace && same(ace.getValue()))) &&
                (!ta || (ta.isConnected !== false && same(ta.value)));
            });
            return { status: 'auto-ready', selectedLang };
          }

          if (submitBtn) submitBtn.scrollIntoView({ behavior: 'smooth', block: 'center' });
          return { status: hasCaptcha ? 'captcha' : (filled ? 'manual-ready' : 'partial'), selectedLang, filled };
        })();
      `)

      if (!currentPage(job, url) || job.submitted) return
      if (res?.status === 'wrong-problem') {
        job.completed = true
        revealWindow('请核对 Codeforces 题号')
        emitStatus({ phase: 'error', platform: 'CF', problem: job.problem,
          text: '提交页题号与当前解法不符，已停止助交。请从训练计划重新打开题目。' })
        return
      }
      if (res?.status === 'challenge') {
        revealWindow(`Codeforces 安全校验 · ${probCode}`)
        emitStatus({
          phase: 'challenge',
          platform: 'CF',
          problem: job.problem,
          text: 'Codeforces 弹出 Cloudflare 校验，请在新窗口勾选通过，通过后毛怪会自动提交～',
        })
        return
      }

      if (res?.status === 'auto-ready') {
        job.filled = true
        job.autoClicked = true
        scheduleSubmitClick(job, url, 220)
        const langLabel = res.selectedLang || 'GNU G++20'
        emitStatus({
          phase: 'submitting',
          platform: 'CF',
          problem: job.problem,
          text: `正在用 ${langLabel} 提交 CF ${probCode}，等待 Codeforces 接收…`,
        })
        // Guard: if still stuck on submit page after 10s (e.g., Turnstile popped late), surface window
        clearTimeout(submitGuardTimer)
        submitGuardTimer = setTimeout(() => {
          if (currentPage(job, url) && !job.submitted) {
            revealWindow(`确认提交 Codeforces ${probCode}`)
            emitStatus({
              phase: 'ready-to-submit',
              platform: 'CF',
              problem: job.problem,
              text: 'Codeforces 提交页需要确认或校验，已为你切出窗口，请点击 Submit～',
            })
          }
        }, 10000)
        return
      }

      if (res?.status === 'no-form') {
        revealWindow('请检查 Codeforces 提交页')
        emitStatus({ phase: 'error', platform: 'CF', problem: job.problem,
          text: '没有找到提交表单，未自动提交。请检查原站页面后重试。' })
        return
      }
      if (res?.status === 'captcha' || res?.status === 'manual-ready' || res?.status === 'partial') {
        job.filled = true
        revealWindow(`确认提交 Codeforces ${probCode}`)
        const lineCount = codeStr.split(/\r?\n/).length
        const manual = res.filled === false ? '请手动粘贴代码，核对账号、题号和 C++ 编译器后提交。'
          : '请核对账号、题号、代码和 C++ 编译器，完成页面验证后点击 Submit。'
        await ojWin.webContents.executeJavaScript(
          bannerScript(
            `请确认 CF ${probCode}（${lineCount} 行）`,
            manual,
            res.status === 'captcha' ? 'warn' : 'success',
          ),
        )
        if (!currentPage(job, url)) return
        emitStatus({
          phase: 'ready-to-submit',
          platform: 'CF',
          problem: job.problem,
          text: `CF ${probCode} · ${manual}`,
        })
      }
    } catch {
      // ignore transient reload
    }
  }

  async function handleLuoguPageReady(url) {
    const job = activeJob
    if (!currentPage(job, url)) return

    if (/luogu\.com\.cn\/auth\/login/i.test(url)) {
      job.returnAfterLogin = true
      revealWindow(`请先登录洛谷 · ${job.problem.code}`)
      await ojWin.webContents.executeJavaScript(
        bannerScript(
          '需要先登录洛谷账号',
          '登录一次后会话会长期保留，登录完成毛怪会自动跳回本题并提交 C++ 代码！',
          'warn',
        ),
      )
      if (!currentPage(job, url)) return
      emitStatus({
        phase: 'need-login',
        platform: 'LG',
        problem: job.problem,
        text: '检测到洛谷尚未登录，已弹出登录窗口，登录完毛怪会自动继续提交～',
      })
      return
    }

    const page = judgePage(url, 'LG')
    if (job.submitted || !page) return
    if (page.pathname.toUpperCase() === '/PROBLEM/' + String(job.problem.code).toUpperCase()) {
      const codeStr = job.code
      const probCode = String(job.problem.code || '').toUpperCase()
      const allowAutoClick = job.silent && !job.autoClicked

      const tryFillLuogu = async (attempt) => {
        if (!currentPage(job, url) || job.submitted) return
        try {
          const result = await ojWin.webContents.executeJavaScript(`
            (() => {
              const code = ${JSON.stringify(codeStr)};
              const allowAutoClick = ${JSON.stringify(allowAutoClick)};
              const bodyText = (document.body && document.body.innerText) || '';

              if (/请先登录|登录后.*提交|立即登录/.test(bodyText)
                  && !document.querySelector('.cm-content, .CodeMirror, .monaco-editor, textarea')) {
                return { status: 'need-login' };
              }

              const hasEditor = !!(
                document.querySelector('.monaco-editor') ||
                document.querySelector('.cm-content') ||
                document.querySelector('.CodeMirror') ||
                document.querySelector('textarea')
              );
              if (!hasEditor) {
                // A submit button can render before the editor. Only open an explicit tab.
                const tabs = Array.from(document.querySelectorAll('a[href="#submit"], [role="tab"]'));
                const tab = tabs.find(b => !b.form && !b.disabled && /提交答案|提交代码/.test((b.textContent || '').trim()));
                if (tab && tab.getAttribute('aria-selected') !== 'true') {
                  tab.click();
                  return { status: 'clicked-tab' };
                }
                return { status: 'waiting' };
              }

              let readSource;
              try {
                if (window.monaco && window.monaco.editor) {
                  const models = window.monaco.editor.getModels();
                  if (models?.length > 1) return { status: 'editor-found-paste' };
                  if (models?.length === 1) {
                    const model = models[0];
                    model.setValue(code);
                    readSource = () => {
                      const current = window.monaco.editor.getModels();
                      return current.length === 1 && current[0] === model ? model.getValue() : null;
                    };
                  }
                }
              } catch {}

              if (!readSource) {
                const cm5 = document.querySelector('.CodeMirror');
                if (cm5 && cm5.CodeMirror && typeof cm5.CodeMirror.setValue === 'function') {
                  cm5.CodeMirror.setValue(code);
                  readSource = () => cm5.isConnected ? cm5.CodeMirror.getValue() : null;
                }
              }

              if (!readSource) {
                const cmContent = document.querySelector('.cm-content');
                if (cmContent) {
                  const view = cmContent.cmView && cmContent.cmView.view;
                  if (view && typeof view.dispatch === 'function') {
                    view.dispatch({
                      changes: { from: 0, to: view.state.doc.length, insert: code },
                    });
                    readSource = () => cmContent.isConnected ? view.state.doc.toString() : null;
                  }
                }
              }

              if (!readSource) {
                const ta = document.querySelector('textarea');
                if (ta) {
                  const setter = Object.getOwnPropertyDescriptor(window.HTMLTextAreaElement.prototype, 'value')?.set;
                  if (setter) setter.call(ta, code);
                  else ta.value = code;
                  ta.dispatchEvent(new Event('input', { bubbles: true }));
                  ta.dispatchEvent(new Event('change', { bubbles: true }));
                  readSource = () => ta.isConnected ? ta.value : null;
                }
              }

              // Prefer C++20/17 when a native select is present
              let language, compiler;
              const selects = Array.from(document.querySelectorAll('select'));
              for (const sel of selects) {
                const opts = Array.from(sel.options || []);
                const hit = opts.find((o) => /C\\+\\+20|C\\+\\+17|C\\+\\+14/i.test(o.text));
                if (hit) {
                  sel.value = hit.value;
                  language = sel;
                  compiler = hit;
                  sel.dispatchEvent(new Event('change', { bubbles: true }));
                  break;
                }
              }

              // Detect captcha input / image — NEVER bypass; reveal window for user
              const hasCaptcha = !!(
                document.querySelector('input[placeholder*="验证码"], img[src*="captcha"], .captcha, iframe[src*="captcha"], iframe[src*="turnstile"]')
              );

              const btns = Array.from(document.querySelectorAll('button'));
              const submitBtn = btns.find((b) => /提交评测|提交代码/.test((b.textContent || '').trim()) && !b.disabled);

              if (readSource && compiler && allowAutoClick && !hasCaptcha && submitBtn) {
                const prepare = ${prepareSubmit.toString()};
                const problem = document.querySelector('[name="submittedProblemCode"]');
                prepare(submitBtn, ${JSON.stringify(job.id)}, language, compiler, code, same => {
                  return document.querySelector('[name="submittedProblemCode"]') === problem &&
                    (!problem || (problem.isConnected && problem.value.toUpperCase() === ${JSON.stringify(probCode)})) &&
                    same(readSource());
                });
                return { status: 'auto-ready' };
              }

              return { status: hasCaptcha ? 'captcha' : (readSource ? 'manual-ready' : 'editor-found-paste') };
            })();
          `)

          if (!currentPage(job, url) || job.submitted) return
          if (result?.status === 'need-login') {
            job.returnAfterLogin = true
            revealWindow(`请先登录洛谷 · ${probCode}`)
            await ojWin.webContents.executeJavaScript(
              bannerScript(
                '当前洛谷未登录',
                '请先登录洛谷账号（代码已复制到剪贴板），登录完即可提交。',
                'warn',
              ),
            )
            if (!currentPage(job, url)) return
            emitStatus({
              phase: 'need-login',
              platform: 'LG',
              problem: job.problem,
              text: '检测到洛谷尚未登录，已弹出登录窗口，请登录后提交～',
            })
            return
          }

          if (result?.status === 'auto-ready') {
            job.filled = true
            job.autoClicked = true
            scheduleSubmitClick(job, url, 260)
            emitStatus({
              phase: 'submitting',
              platform: 'LG',
              problem: job.problem,
              text: `正在向洛谷提交 ${probCode}，等待跳转评测记录…`,
            })
            clearTimeout(submitGuardTimer)
            submitGuardTimer = setTimeout(() => {
              if (currentPage(job, url) && !job.submitted) {
                revealWindow(`确认提交洛谷 ${probCode}`)
                emitStatus({
                  phase: 'ready-to-submit',
                  platform: 'LG',
                  problem: job.problem,
                  text: '洛谷提交区需要确认或输入验证码，已为你切出窗口～',
                })
              }
            }, 7000)
            return
          }

          if (result?.status === 'captcha' || result?.status === 'manual-ready' || result?.status === 'editor-found-paste') {
            job.filled = true
            revealWindow(`确认提交洛谷 ${probCode}`)
            const lineCount = codeStr.split(/\r?\n/).length
            await ojWin.webContents.executeJavaScript(
              bannerScript(
                result.status === 'captcha'
                  ? `洛谷需要验证码 · 已填好 ${probCode}（${lineCount} 行）`
                  : result.status === 'manual-ready'
                    ? `已自动填入洛谷 ${probCode} 的 C++ 代码（${lineCount} 行）`
                    : `洛谷 ${probCode} 提交区已打开（代码在剪贴板）`,
                result.status === 'editor-found-paste'
                  ? '请按 Ctrl+V 粘贴后点击「提交评测」，毛怪会自动隐身并实时回报评测结果！'
                  : '请输入验证码或核对语言后点击「提交评测」，毛怪会自动隐身并实时回报评测结果！',
                result.status === 'captcha' ? 'warn' : 'success',
              ),
            )
            if (!currentPage(job, url)) return
            emitStatus({
              phase: 'ready-to-submit',
              platform: 'LG',
              problem: job.problem,
              text: result.status === 'captcha'
                ? `洛谷 ${probCode} 代码已填好，请输入验证码后点「提交评测」，毛怪自动盯结果！`
                : `洛谷 ${probCode} 已就绪，点「提交评测」后毛怪自动盯结果！`,
            })
            return
          }

        } catch {
          // The SPA may still be loading its editor.
        }
        if (!currentPage(job, url) || job.submitted) return
        if (attempt < 18) {
          setTimeout(() => void tryFillLuogu(attempt + 1), 400)
        } else {
          revealWindow('请检查洛谷提交页')
          emitStatus({ phase: 'error', platform: 'LG', problem: job.problem,
            text: '未找到可用的代码编辑器，未自动提交。请检查原站页面后重试。' })
        }
      }

      void tryFillLuogu(0)
    }
  }

  function startCfTracking() {
    clearWatchers()
    const job = activeJob
    if (!isCurrent(job)) return
    const cf = parseCfCode(job.problem.code)
    let attempts = 0
    let querying = false
    pollTimer = setInterval(async () => {
      if (!isCurrent(job)) return
      if (++attempts > 50) {
        job.completed = true
        clearWatchers()
        emitStatus({
          phase: 'timeout', platform: 'CF', problem: job.problem,
          text: '还没有核实本次 Codeforces 判题结果，计划和奖励未更新。请稍后同步提交记录。',
        })
        return
      }
      if (querying || !job.handle || !job.confirmedHandle || !cf || !backendApi) return
      querying = true
      try {
        const query = new URLSearchParams({
          handle: job.handle, contestId: String(cf.contestId), index: cf.index,
          afterEpoch: String(job.startedEpoch),
        })
        if (job.submissionId) query.set('submissionId', job.submissionId)
        const res = await backendApi('/ide/cf/recent?' + query, 'GET')
        if (!isCurrent(job) || !res?.found || !(res.createdAt >= job.startedEpoch)) return
        const id = String(res.id)
        if (!/^[1-9]\d*$/.test(id) || (job.submissionId && job.submissionId !== id)) return
        job.submissionId = id
        if (res.testing) {
          emitStatus({
            phase: 'judging', platform: 'CF', problem: job.problem,
            passedTestCount: res.passedTestCount || 0,
            text: `Codeforces ${job.problem.code} 评测中（已过 ${res.passedTestCount || 0} 组）…`,
          })
          // Only use the browser to follow an exact submission verified by the account API.
          if (!cfDomWatchTimer) startCfDomTracking(job, id, res.submissionUrl)
          return
        }
        if (!res.verdict || res.verdict === 'TESTING') return
        emitVerdict(job, {
          platform: 'Codeforces', platformCode: 'CF',
          accepted: res.verdict === 'OK',
          verdict: res.verdict,
          passedTestCount: res.passedTestCount || 0,
          timeMs: res.timeMs || 0,
          memoryKb: res.memoryKb || 0,
          submissionUrl: res.submissionUrl || '',
        })
      } catch {
        // A temporarily unavailable API is not evidence of a solve.
      } finally {
        querying = false
      }
    }, 2400)
  }

  function startCfDomTracking(job, id, submissionUrl) {
    if (!isCurrent(job) || !ojWin || ojWin.isDestroyed()) return
    cfDomWatchTimer = setInterval(async () => {
      if (!isCurrent(job) || !ojWin || ojWin.isDestroyed()) return
      const url = ojWin.webContents.getURL()
      if (!judgePage(url, 'CF')) return
      try {
        const row = await ojWin.webContents.executeJavaScript(`
          (() => {
            const tr = document.querySelector('table.status-frame-datatable tr[data-submission-id="${id}"]');
            const cell = tr?.querySelector('td.status-verdict-cell');
            if (!cell || cell.getAttribute('waiting') === 'true' || cell.querySelector('.verdict-waiting')) return null;
            const text = cell.textContent.trim();
            const accepted = !!cell.querySelector('.verdict-accepted') || /^Accepted$/i.test(text);
            const rejected = !!cell.querySelector('.verdict-rejected') || /^(Wrong answer|Time limit exceeded|Memory limit exceeded|Runtime error|Compilation error|Skipped)/i.test(text);
            if (!accepted && !rejected) return null;
            return {
              subId: tr.getAttribute('data-submission-id'), text, accepted,
              timeText: tr.querySelector('td.time-consumed-cell')?.textContent,
              memText: tr.querySelector('td.memory-consumed-cell')?.textContent,
            };
          })();
        `)
        if (!currentPage(job, url) || !row?.text || row.subId !== id) return
        emitVerdict(job, {
          platform: 'Codeforces', platformCode: 'CF',
          accepted: !!row.accepted, verdict: row.accepted ? 'OK' : row.text,
          timeMs: parseInt(row.timeText, 10) || 0,
          memoryKb: parseInt(row.memText, 10) || 0,
          submissionUrl,
        })
      } catch {
        // Continue checking the same submission through the API.
      }
    }, 2000)
  }

  function startLuoguRecordTracking(recordUrl, recordId) {
    clearInterval(luoguWatchTimer)
    const job = activeJob
    let ticks = 0
    luoguWatchTimer = setInterval(async () => {
      if (!isCurrent(job)) return
      if (++ticks > 90 || !ojWin || ojWin.isDestroyed()) {
        job.completed = true
        clearWatchers()
        emitStatus({ phase: 'timeout', platform: 'LG', problem: job.problem,
          text: '未能核实本次洛谷结果，未更改计划和奖励。请打开评测记录确认。' })
        return
      }
      const url = ojWin.webContents.getURL()
      if (judgePage(url, 'LG')?.pathname.replace(/\/$/, '') !== '/record/' + recordId) return
      try {
        const res = await ojWin.webContents.executeJavaScript(`
          (() => {
            // Read the overall status only. A failed submission can have accepted individual cases.
            const info = document.querySelector('.info-rows');
            const problem = (info || document).querySelector('a[href^="/problem/"]');
            const problemCode = problem?.getAttribute('href')?.split('/')[2];
            if (!problemCode || problemCode.toUpperCase() !== ${JSON.stringify(String(job.problem.code).toUpperCase())}) return null;
            const status = info?.querySelector('[class*="status"], [class*="verdict"]') ||
              document.querySelector('.header [class*="status"], .header [class*="verdict"]');
            const text = (status || info)?.textContent?.trim() || '';
            const verdicts = text.match(/\\b(?:Waiting|Judging|Compiling|Fetching|Unaccepted|Accepted|Compile Error|Runtime Error|Time Limit Exceeded|Memory Limit Exceeded|Wrong Answer)\\b|等待评测|正在评测|正在编译|编译错误/g);
            if (verdicts?.length !== 1 || /Waiting|Judging|Compiling|Fetching|等待|正在/.test(verdicts[0])) return null;
            const scoreMatch = text.match(/(\\d{1,3})\\s*(?:分|pts)/);
            const accepted = verdicts[0] === 'Accepted';
            return { accepted, verdict: verdicts[0], score: scoreMatch ? Number(scoreMatch[1]) : undefined };
          })();
        `)
        if (!currentPage(job, url) || !res?.verdict) return
        emitVerdict(job, {
          platform: '洛谷', platformCode: 'LG',
          accepted: !!res.accepted,
          verdict: res.verdict + (typeof res.score === 'number' && !res.accepted ? ` (${res.score}分)` : ''),
          score: res.score,
          submissionUrl: recordUrl,
        })
      } catch {
        // Wait for the record page to finish rendering.
      }
    }, 1200)
  }

  function close() {
    activeJob = null
    clearWatchers()
    if (ojWin && !ojWin.isDestroyed()) {
      ojWin.close()
    }
    ojWin = null
  }

  return {
    openLoginPage,
    openSubmit,
    showWindow,
    close,
  }
}

module.exports = {
  createOjSubmitter,
  buildSubmitUrl,
  parseCfCode,
}
