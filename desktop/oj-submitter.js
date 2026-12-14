const { BrowserWindow, clipboard } = require('electron')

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

function createOjSubmitter({ iconPath, backendApi, onStatus, onVerdict } = {}) {
  let ojWin = null
  let activeJob = null
  let pollTimer = null
  let luoguWatchTimer = null
  let cfDomWatchTimer = null
  let submitGuardTimer = null

  function clearWatchers() {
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

    ojWin.on('closed', () => {
      ojWin = null
      clearInterval(luoguWatchTimer)
      clearInterval(cfDomWatchTimer)
      clearTimeout(submitGuardTimer)
      luoguWatchTimer = null
      cfDomWatchTimer = null
      submitGuardTimer = null
    })

    ojWin.webContents.on('did-finish-load', () => {
      void handlePageReady()
    })

    ojWin.webContents.on('did-navigate', (_e, url) => {
      void handleNavigation(url)
    })

    ojWin.webContents.on('did-navigate-in-page', (_e, url) => {
      void handleNavigation(url)
    })

    ojWin.webContents.on('did-fail-load', (_e, errorCode, errorDescription) => {
      if (!activeJob || activeJob.completed || errorCode === -3) return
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
    win.loadURL(url)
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

  function emitVerdict(payload) {
    clearWatchers()
    if (activeJob) activeJob.completed = true
    if (typeof onVerdict === 'function') onVerdict(payload)
  }

  async function openSubmit({ problem, code, handle = '', taskId = '', silent = true }) {
    if (!problem || !code) {
      return { ok: false, error: '缺少题目或 C++ 代码' }
    }
    clearWatchers()

    try {
      clipboard.writeText(code)
    } catch {
      // ignore clipboard error
    }

    const platform = String(problem.platform || 'CF').toUpperCase()
    const targetUrl = buildSubmitUrl(problem)

    activeJob = {
      id: `oj-${Date.now()}`,
      platform,
      problem,
      taskId: taskId || '',
      code,
      handle: String(handle || '').trim(),
      targetUrl,
      silent: !!silent,
      startedEpoch: Math.floor(Date.now() / 1000) - 5,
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
    win.loadURL(targetUrl)
    return { ok: true, url: targetUrl, platform, silent: !!silent }
  }

  async function handleNavigation(url) {
    if (!activeJob || activeJob.completed || !ojWin || ojWin.isDestroyed()) return
    const u = String(url || '')

    if (activeJob.platform === 'CF') {
      if (activeJob.returnAfterLogin && /codeforces\.com/i.test(u) && !/\/enter/i.test(u)) {
        activeJob.returnAfterLogin = false
        ojWin.loadURL(activeJob.targetUrl)
        return
      }
      if (
        activeJob.filled &&
        !activeJob.submitted &&
        /codeforces\.com\/(?:problemset\/status|contest\/\d+\/(?:my|status|submission)|gym\/\d+\/(?:my|status|submission)|submissions\/)/i.test(u)
      ) {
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
        ojWin.loadURL(activeJob.targetUrl)
        return
      }
      const recMatch = u.match(/luogu\.com\.cn\/record\/(\d+)/i)
      if (recMatch && !activeJob.submitted) {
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

    if (activeJob.platform === 'CF') {
      await handleCfPageReady(url)
    } else if (activeJob.platform === 'LG') {
      await handleLuoguPageReady(url)
    }
  }

  async function handleCfPageReady(url) {
    if (!ojWin || ojWin.isDestroyed() || !activeJob) return

    // Need login -> surface window for the user to log in directly
    if (/codeforces\.com\/enter/i.test(url)) {
      activeJob.returnAfterLogin = true
      revealWindow(`请先登录 Codeforces · ${activeJob.problem.code}`)
      await ojWin.webContents.executeJavaScript(
        bannerScript(
          '需要先登录 Codeforces 账号',
          '只需登录这一次（会话会自动保存），登录完毛怪会立刻自动提交你的 C++ 代码！',
          'warn',
        ),
      )
      emitStatus({
        phase: 'need-login',
        platform: 'CF',
        problem: activeJob.problem,
        text: '检测到 Codeforces 尚未登录，已弹出登录窗口，登录完毛怪会自动继续提交～',
      })
      return
    }

    // Grab logged-in CF handle from page header
    try {
      const detectedHandle = await ojWin.webContents.executeJavaScript(`
        (() => {
          const a = document.querySelector('.lang-chooser a[href^="/profile/"]');
          return a ? (a.textContent || '').trim() : '';
        })();
      `)
      if (detectedHandle && !activeJob.handle) {
        activeJob.handle = detectedHandle
      }
    } catch {
      // ignore
    }

    if (activeJob.submitted) {
      startCfDomTracking()
      return
    }

    // Check if CF returned to submit page with a form validation error (e.g. duplicate code)
    if (activeJob.autoClicked && /codeforces\.com\/.*\/submit/i.test(url)) {
      try {
        const cfErr = await ojWin.webContents.executeJavaScript(`
          (() => {
            const errs = Array.from(document.querySelectorAll('.error, .for__source, .for__submittedProblemCode'))
              .map((e) => (e.textContent || '').trim())
              .filter(Boolean);
            return errs.join('；');
          })();
        `)
        if (cfErr) {
          clearTimeout(submitGuardTimer)
          activeJob.completed = true
          const friendly = /same code before/i.test(cfErr)
            ? 'Codeforces 拒绝提交：不能重复提交与上次完全相同的代码（改一行注释或代码即可再交）。'
            : `Codeforces 提交表单提示：${cfErr}`
          emitStatus({
            phase: 'error',
            platform: 'CF',
            problem: activeJob.problem,
            text: friendly,
          })
          return
        }
      } catch {
        // ignore
      }
    }

    // Detect Cloudflare challenge or fill & auto-submit form
    try {
      const probCode = String(activeJob.problem.code || '').toUpperCase()
      const codeStr = activeJob.code
      const allowAutoClick = activeJob.silent && !activeJob.autoClicked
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
          if (probInput && !probInput.value) {
            probInput.value = probCode;
            probInput.dispatchEvent(new Event('input', { bubbles: true }));
            probInput.dispatchEvent(new Event('change', { bubbles: true }));
          }

          // 2. Select preferred GNU G++20/23/17 compiler
          const langSel = form.querySelector('select[name="programTypeId"]');
          let selectedLang = '';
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
                selectedLang = hit.text.trim();
                langSel.dispatchEvent(new Event('change', { bubbles: true }));
                break;
              }
            }
          }

          // 3. Fill Ace Editor and/or raw textarea
          let filled = false;
          try {
            const editorEl = document.getElementById('editor');
            if (editorEl && window.ace && typeof window.ace.edit === 'function') {
              const ed = window.ace.edit('editor');
              ed.setValue(code, -1);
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

          if (filled && allowAutoClick && !hasCaptcha && submitBtn && !submitBtn.disabled) {
            setTimeout(() => {
              try { submitBtn.click(); } catch {}
            }, 220);
            return { status: 'auto-submitted', selectedLang };
          }

          if (submitBtn) submitBtn.scrollIntoView({ behavior: 'smooth', block: 'center' });
          return { status: hasCaptcha ? 'captcha' : (filled ? 'manual-ready' : 'partial'), selectedLang };
        })();
      `)

      if (res?.status === 'challenge') {
        revealWindow(`Codeforces 安全校验 · ${probCode}`)
        emitStatus({
          phase: 'challenge',
          platform: 'CF',
          problem: activeJob.problem,
          text: 'Codeforces 弹出 Cloudflare 校验，请在新窗口勾选通过，通过后毛怪会自动提交～',
        })
        return
      }

      if (res?.status === 'auto-submitted') {
        activeJob.filled = true
        activeJob.autoClicked = true
        const langLabel = res.selectedLang || 'GNU G++20'
        emitStatus({
          phase: 'submitting',
          platform: 'CF',
          problem: activeJob.problem,
          text: `已自动用 ${langLabel} 提交 CF ${probCode}，正在等待 Codeforces 接收…`,
        })
        // Guard: if still stuck on submit page after 10s (e.g., Turnstile popped late), surface window
        clearTimeout(submitGuardTimer)
        submitGuardTimer = setTimeout(() => {
          if (activeJob && !activeJob.submitted && !activeJob.completed && ojWin && !ojWin.isDestroyed()) {
            revealWindow(`确认提交 Codeforces ${probCode}`)
            emitStatus({
              phase: 'ready-to-submit',
              platform: 'CF',
              problem: activeJob.problem,
              text: 'Codeforces 提交页需要确认或校验，已为你切出窗口，请点击 Submit～',
            })
          }
        }, 10000)
        return
      }

      if (res?.status === 'captcha' || res?.status === 'manual-ready' || res?.status === 'partial') {
        activeJob.filled = true
        revealWindow(`确认提交 Codeforces ${probCode}`)
        const lineCount = codeStr.split(/\r?\n/).length
        await ojWin.webContents.executeJavaScript(
          bannerScript(
            res.status === 'captcha'
              ? `页面含人机校验 · 已填好 CF ${probCode}（${lineCount} 行）`
              : `已自动填入 CF ${probCode} 的 C++ 代码（${lineCount} 行）`,
            '请完成校验并点击下方 Submit，提交后毛怪会自动隐身并在后台实时汇报判题结果！',
            res.status === 'captcha' ? 'warn' : 'success',
          ),
        )
        emitStatus({
          phase: 'ready-to-submit',
          platform: 'CF',
          problem: activeJob.problem,
          text: res.status === 'captcha'
            ? `CF ${probCode} 代码已填好，请完成人机验证后点击 Submit，毛怪自动追踪结果！`
            : `CF ${probCode} 代码已填好，请点击 Submit，毛怪自动追踪结果！`,
        })
      }
    } catch {
      // ignore transient reload
    }
  }

  async function handleLuoguPageReady(url) {
    if (!ojWin || ojWin.isDestroyed() || !activeJob) return

    if (/luogu\.com\.cn\/auth\/login/i.test(url)) {
      activeJob.returnAfterLogin = true
      revealWindow(`请先登录洛谷 · ${activeJob.problem.code}`)
      await ojWin.webContents.executeJavaScript(
        bannerScript(
          '需要先登录洛谷账号',
          '登录一次后会话会长期保留，登录完成毛怪会自动跳回本题并提交 C++ 代码！',
          'warn',
        ),
      )
      emitStatus({
        phase: 'need-login',
        platform: 'LG',
        problem: activeJob.problem,
        text: '检测到洛谷尚未登录，已弹出登录窗口，登录完毛怪会自动继续提交～',
      })
      return
    }

    const recMatch = url.match(/luogu\.com\.cn\/record\/(\d+)/i)
    if (recMatch) {
      if (!activeJob.submitted) {
        activeJob.submitted = true
        activeJob.luoguRecordId = recMatch[1]
        activeJob.luoguRecordUrl = url
      }
      startLuoguRecordTracking(url, recMatch[1])
      return
    }

    if (/luogu\.com\.cn\/problem\//i.test(url)) {
      const codeStr = activeJob.code
      const probCode = String(activeJob.problem.code || '').toUpperCase()
      const allowAutoClick = activeJob.silent && !activeJob.autoClicked

      const tryFillLuogu = async (attempt) => {
        if (!ojWin || ojWin.isDestroyed() || !activeJob || activeJob.submitted || activeJob.completed) return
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
                const btns = Array.from(document.querySelectorAll('a, button'));
                const subBtn = btns.find((b) => /提交答案|提交代码/.test((b.textContent || '').trim()));
                if (subBtn) {
                  subBtn.click();
                  return { status: 'clicked-tab' };
                }
                return { status: 'waiting' };
              }

              let filled = false;
              try {
                if (window.monaco && window.monaco.editor) {
                  const models = window.monaco.editor.getModels();
                  if (models && models.length > 0) {
                    models[0].setValue(code);
                    filled = true;
                  }
                }
              } catch {}

              if (!filled) {
                const cm5 = document.querySelector('.CodeMirror');
                if (cm5 && cm5.CodeMirror && typeof cm5.CodeMirror.setValue === 'function') {
                  cm5.CodeMirror.setValue(code);
                  filled = true;
                }
              }

              if (!filled) {
                const cmContent = document.querySelector('.cm-content');
                if (cmContent) {
                  const view = cmContent.cmView && cmContent.cmView.view;
                  if (view && typeof view.dispatch === 'function') {
                    view.dispatch({
                      changes: { from: 0, to: view.state.doc.length, insert: code },
                    });
                    filled = true;
                  }
                }
              }

              if (!filled) {
                const ta = document.querySelector('textarea');
                if (ta) {
                  const setter = Object.getOwnPropertyDescriptor(window.HTMLTextAreaElement.prototype, 'value')?.set;
                  if (setter) setter.call(ta, code);
                  else ta.value = code;
                  ta.dispatchEvent(new Event('input', { bubbles: true }));
                  ta.dispatchEvent(new Event('change', { bubbles: true }));
                  filled = true;
                }
              }

              // Prefer C++20/17 when a native select is present
              const selects = Array.from(document.querySelectorAll('select'));
              for (const sel of selects) {
                const opts = Array.from(sel.options || []);
                const hit = opts.find((o) => /C\\+\\+20|C\\+\\+17|C\\+\\+14/i.test(o.text));
                if (hit) {
                  sel.value = hit.value;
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

              if (filled && allowAutoClick && !hasCaptcha && submitBtn) {
                setTimeout(() => {
                  try { submitBtn.click(); } catch {}
                }, 260);
                return { status: 'auto-submitted' };
              }

              return { status: hasCaptcha ? 'captcha' : (filled ? 'manual-ready' : 'editor-found-paste') };
            })();
          `)

          if (result?.status === 'need-login') {
            activeJob.returnAfterLogin = true
            revealWindow(`请先登录洛谷 · ${probCode}`)
            await ojWin.webContents.executeJavaScript(
              bannerScript(
                '当前洛谷未登录',
                '请先登录洛谷账号（代码已复制到剪贴板），登录完即可提交。',
                'warn',
              ),
            )
            emitStatus({
              phase: 'need-login',
              platform: 'LG',
              problem: activeJob.problem,
              text: '检测到洛谷尚未登录，已弹出登录窗口，请登录后提交～',
            })
            return
          }

          if (result?.status === 'auto-submitted') {
            activeJob.filled = true
            activeJob.autoClicked = true
            emitStatus({
              phase: 'submitting',
              platform: 'LG',
              problem: activeJob.problem,
              text: `已自动向洛谷提交 ${probCode}，正在等待跳转评测记录…`,
            })
            clearTimeout(submitGuardTimer)
            submitGuardTimer = setTimeout(() => {
              if (activeJob && !activeJob.submitted && !activeJob.completed && ojWin && !ojWin.isDestroyed()) {
                revealWindow(`确认提交洛谷 ${probCode}`)
                emitStatus({
                  phase: 'ready-to-submit',
                  platform: 'LG',
                  problem: activeJob.problem,
                  text: '洛谷提交区需要确认或输入验证码，已为你切出窗口～',
                })
              }
            }, 7000)
            return
          }

          if (result?.status === 'captcha' || result?.status === 'manual-ready' || result?.status === 'editor-found-paste') {
            activeJob.filled = true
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
            emitStatus({
              phase: 'ready-to-submit',
              platform: 'LG',
              problem: activeJob.problem,
              text: result.status === 'captcha'
                ? `洛谷 ${probCode} 代码已填好，请输入验证码后点「提交评测」，毛怪自动盯结果！`
                : `洛谷 ${probCode} 已就绪，点「提交评测」后毛怪自动盯结果！`,
            })
            return
          }

          if (attempt < 18) {
            setTimeout(() => void tryFillLuogu(attempt + 1), 360)
          }
        } catch {
          if (attempt < 18) setTimeout(() => void tryFillLuogu(attempt + 1), 450)
        }
      }

      void tryFillLuogu(0)
    }
  }

  function startCfTracking() {
    clearWatchers()
    startCfDomTracking()

    if (!activeJob || !backendApi) return
    const cf = parseCfCode(activeJob.problem.code)
    if (!cf) return

    let attempts = 0
    pollTimer = setInterval(async () => {
      if (!activeJob || activeJob.completed) {
        clearInterval(pollTimer)
        return
      }
      attempts++
      if (attempts > 50) {
        clearInterval(pollTimer)
        emitStatus({
          phase: 'timeout',
          platform: 'CF',
          problem: activeJob.problem,
          text: 'Codeforces 评测排队较久，你可以稍后点同步查看结果。',
        })
        return
      }
      if (!activeJob.handle) return
      try {
        const q = `/ide/cf/recent?handle=${encodeURIComponent(activeJob.handle)}&contestId=${cf.contestId}&index=${encodeURIComponent(cf.index)}&afterEpoch=${activeJob.startedEpoch}`
        const res = await backendApi(q, 'GET')
        if (!res || !res.found) return
        if (res.testing) {
          emitStatus({
            phase: 'judging',
            platform: 'CF',
            problem: activeJob.problem,
            passedTestCount: res.passedTestCount || 0,
            text: `Codeforces ${activeJob.problem.code} 评测中（已过 ${res.passedTestCount || 0} 组）…`,
          })
          return
        }
        const accepted = !!res.accepted
        const verdict = res.verdict || (accepted ? 'OK' : 'UNKNOWN')
        emitVerdict({
          platform: 'Codeforces',
          platformCode: 'CF',
          problem: activeJob.problem,
          taskId: activeJob.taskId,
          accepted,
          verdict,
          passedTestCount: res.passedTestCount || 0,
          timeMs: res.timeMs || 0,
          memoryKb: res.memoryKb || 0,
          submissionUrl: res.submissionUrl || '',
        })
      } catch {
        // retry next tick
      }
    }, 2400)
  }

  function startCfDomTracking() {
    clearInterval(cfDomWatchTimer)
    if (!activeJob || activeJob.completed) return
    const expectedCode = String(activeJob.problem.code || '').toUpperCase()
    cfDomWatchTimer = setInterval(async () => {
      if (!ojWin || ojWin.isDestroyed() || !activeJob || activeJob.completed) {
        clearInterval(cfDomWatchTimer)
        return
      }
      try {
        const domRes = await ojWin.webContents.executeJavaScript(`
          (() => {
            const rows = Array.from(document.querySelectorAll('table.status-frame-datatable tr[data-submission-id]'));
            if (!rows.length) return null;
            const first = rows[0];
            const probLink = first.querySelector('td[data-problemId] a, td:nth-child(4) a');
            const probHref = probLink ? (probLink.getAttribute('href') || '') : '';
            const probText = probLink ? (probLink.textContent || '') : '';
            const verdictCell = first.querySelector('td.status-verdict-cell');
            if (!verdictCell) return null;
            const waiting = verdictCell.getAttribute('waiting') === 'true' || !!verdictCell.querySelector('.verdict-waiting');
            const text = (verdictCell.textContent || '').trim();
            const accepted = !!verdictCell.querySelector('.verdict-accepted') || /^Accepted$/i.test(text);
            const subId = first.getAttribute('data-submission-id') || '';
            const timeText = (first.querySelector('td.time-consumed-cell')?.textContent || '').trim();
            const memText = (first.querySelector('td.memory-consumed-cell')?.textContent || '').trim();
            return { subId, probHref, probText, waiting, text, accepted, timeText, memText };
          })();
        `)
        if (!domRes || !domRes.text) return
        const cf = parseCfCode(expectedCode)
        const matchesProblem = !cf || domRes.probHref.includes(`/${cf.contestId}/`) || domRes.probText.toUpperCase().includes(cf.index)
        if (!matchesProblem) return
        if (domRes.waiting) {
          emitStatus({
            phase: 'judging',
            platform: 'CF',
            problem: activeJob.problem,
            text: `Codeforces ${expectedCode}：${domRes.text}…`,
          })
          return
        }
        const timeMs = parseInt(domRes.timeText, 10) || 0
        const memoryKb = parseInt(domRes.memText, 10) || 0
        emitVerdict({
          platform: 'Codeforces',
          platformCode: 'CF',
          problem: activeJob.problem,
          taskId: activeJob.taskId,
          accepted: !!domRes.accepted,
          verdict: domRes.accepted ? 'OK' : domRes.text,
          timeMs,
          memoryKb,
          submissionUrl: ojWin.webContents.getURL(),
        })
      } catch {
        // ignore
      }
    }, 2000)
  }

  function startLuoguRecordTracking(recordUrl, recordId) {
    clearInterval(luoguWatchTimer)
    let ticks = 0
    luoguWatchTimer = setInterval(async () => {
      if (!ojWin || ojWin.isDestroyed() || !activeJob || activeJob.completed) {
        clearInterval(luoguWatchTimer)
        return
      }
      ticks++
      if (ticks > 90) {
        clearInterval(luoguWatchTimer)
        return
      }
      try {
        const res = await ojWin.webContents.executeJavaScript(`
          (() => {
            const text = (document.body && document.body.innerText) || '';
            const statusCandidates = Array.from(document.querySelectorAll('.info-rows, .header, .lfe-h1, .status, [class*="status"], [class*="verdict"]'))
              .map((el) => (el.textContent || '').trim())
              .join(' | ');
            const combined = statusCandidates + ' ' + text.slice(0, 1400);

            if (/\\b(Waiting|Judging|Compiling|Fetching)\\b|等待评测|正在评测|正在编译/.test(combined) &&
                !/\\b(Accepted|Unaccepted|Compile Error|Runtime Error|Time Limit Exceeded|Memory Limit Exceeded|Wrong Answer)\\b/.test(statusCandidates)) {
              return { done: false };
            }

            if (/\\bAccepted\\b/.test(combined)) {
              const scoreMatch = combined.match(/(\\d{1,3})\\s*(?:分|pts)/);
              return { done: true, accepted: true, verdict: 'Accepted', score: scoreMatch ? Number(scoreMatch[1]) : 100 };
            }
            if (/\\bCompile Error\\b|编译错误/.test(combined)) {
              return { done: true, accepted: false, verdict: 'Compile Error', score: 0 };
            }
            if (/\\bUnaccepted\\b/.test(combined)) {
              const scoreMatch = combined.match(/\\b(\\d{1,3})\\b\\s*(?:分|pts)?/);
              return { done: true, accepted: false, verdict: 'Unaccepted', score: scoreMatch ? Number(scoreMatch[1]) : 0 };
            }
            return { done: false };
          })();
        `)
        if (!res || !res.done) return
        emitVerdict({
          platform: '洛谷',
          platformCode: 'LG',
          problem: activeJob.problem,
          taskId: activeJob.taskId,
          accepted: !!res.accepted,
          verdict: res.verdict + (typeof res.score === 'number' && !res.accepted ? ` (${res.score}分)` : ''),
          score: res.score,
          submissionUrl: recordUrl || `https://www.luogu.com.cn/record/${recordId}`,
        })
      } catch {
        // ignore transient SPA updates
      }
    }, 1200)
  }

  function close() {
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
