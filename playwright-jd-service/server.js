import express from 'express'
import { chromium, firefox } from 'playwright'
import { v4 as uuidv4 } from 'uuid'
import fs from 'fs'

const PORT = process.env.PORT || 3001
const SESSION_TTL_MS = 10 * 60 * 1000

/** @type {Map<string, Session>} */
const sessions = new Map()
const PROFILE_DIR = process.env.PW_PROFILE_DIR || '/dev/shm/jd-pw-profile'
const UA = 'Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36'

/** @type {'chromium' | 'firefox'} */
let browserEngine = process.env.BROWSER_ENGINE === 'firefox' ? 'firefox' : 'chromium'
const BROWSER_DISABLED = process.env.BROWSER_DISABLED === '1'
const MIN_FREE_MEM_KB = Number(process.env.MIN_FREE_MEM_MB || 600) * 1024

function readMemAvailableKb() {
  try {
    const txt = fs.readFileSync('/proc/meminfo', 'utf8')
    const m = txt.match(/^MemAvailable:\s+(\d+)/m)
    return m ? Number(m[1]) : -1
  } catch {
    return -1
  }
}

function canLaunchBrowser() {
  if (BROWSER_DISABLED) {
    return { ok: false, reason: '京东浏览器服务已禁用（BROWSER_DISABLED=1）' }
  }
  const avail = readMemAvailableKb()
  if (avail > 0 && avail < MIN_FREE_MEM_KB) {
    return {
      ok: false,
      reason: `服务器可用内存不足(${Math.round(avail / 1024)}MB，需要≥${Math.round(MIN_FREE_MEM_KB / 1024)}MB)。请升级ECS至4GB或将侧车部署到其他机器。`
    }
  }
  return { ok: true, memAvailableKb: avail }
}

/** @type {import('playwright').BrowserContext | null} */
let persistentContext = null
/** @type {import('playwright').Browser | null} */
let sharedBrowser = null

const SLIDER_HANDLE_SELECTORS = [
  '.slide-verify-slider-mask-item',
  '.handler.animate',
  '.handler',
  '.slide-btn',
  '.slider-btn'
]

const CAPTCHA_PANEL_SELECTORS = [
  '.JDJRV-wrap .jcap',
  '.JDJRV-spriteWrapper',
  '.JDJRV-wrap',
  '.captcha_modal .captcha_click',
  '.captcha-modal .click-verify',
  '.verify-img-panel',
  '.captcha_click',
  '.click-verify',
  '.slide-verify',
  '.captcha_modal',
  '.captcha-modal',
  '.jcap'
]

const CAPTCHA_WAIT_SELECTOR = CAPTCHA_PANEL_SELECTORS.join(', ')

const CAPTCHA_FALLBACK_SELECTORS = [
  '[class*="JDJRV"]',
  '[class*="captcha"]',
  '[class*="verify"]'
]

const REFRESH_BUTTON_SELECTORS = [
  '.jcap_refresh',
  '.jcap-refresh',
  '.refresh-btn',
  '.captcha-refresh',
  '[class*="refresh"]',
  'button[title*="刷新"]',
  'span[title*="刷新"]',
  '.JDJRV-wrap [class*="refresh"]'
]

const CONFIRM_BUTTON_SELECTORS = [
  '.verify-btn',
  '.captcha-btn',
  '.btn-confirm',
  'button:has-text("确认")',
  'button:has-text("验证")',
  '[class*="confirm"]'
]

const app = express()
app.use(express.json({ limit: '10mb' }))

let bootstrapSlots = 0
const MAX_BOOTSTRAP = 1
let lastBootstrapFailAt = 0
const BOOTSTRAP_COOLDOWN_MS = 60000
const SKIP_WARMUP = process.env.SKIP_WARMUP !== '0'

async function withTimeout(promise, ms, label) {
  return Promise.race([
    promise,
    new Promise((_, reject) =>
      setTimeout(() => reject(new Error(`${label} 超时(${ms / 1000}s)`)), ms)
    )
  ])
}

async function acquireBootstrapSlot() {
  while (bootstrapSlots >= MAX_BOOTSTRAP) {
    await new Promise(r => setTimeout(r, 300))
  }
  bootstrapSlots++
}

function releaseBootstrapSlot() {
  bootstrapSlots = Math.max(0, bootstrapSlots - 1)
}

async function resetBrowser() {
  for (const id of [...sessions.keys()]) {
    const s = sessions.get(id)
    s?.page?.close().catch(() => {})
    sessions.delete(id)
  }
  if (persistentContext) {
    await persistentContext.close().catch(() => {})
    persistentContext = null
  }
  sharedBrowser = null
}

async function getPersistentContext() {
  if (persistentContext) {
    try {
      persistentContext.pages()
      return persistentContext
    } catch {
      persistentContext = null
    }
  }

  const profileDir = `${PROFILE_DIR}-${browserEngine}`
  const launcher = browserEngine === 'firefox' ? firefox : chromium
  const launchOpts = {
    headless: true,
    viewport: { width: 1280, height: 800 },
    userAgent: UA
  }

  if (browserEngine === 'chromium') {
    launchOpts.channel = 'chromium'
    launchOpts.args = ['--no-sandbox', '--disable-setuid-sandbox']
    launchOpts.ignoreDefaultArgs = ['--single-process']
  }

  console.log(`[jd-playwright] launching ${browserEngine} persistent context`)
  persistentContext = await launcher.launchPersistentContext(profileDir, launchOpts)
  sharedBrowser = persistentContext.browser?.() ?? null
  console.log(`[jd-playwright] ${browserEngine} persistent context ready`)
  return persistentContext
}

async function switchToFirefox() {
  if (browserEngine === 'firefox') return false
  console.warn('[jd-playwright] chromium unstable, switching to firefox')
  browserEngine = 'firefox'
  await resetBrowser()
  return true
}

async function createSessionPage(sessionId, attempt = 1) {
  if (attempt > 1) await resetBrowser()
  const context = await getPersistentContext()
  console.log(`[jd-playwright] newPage start id=${sessionId} engine=${browserEngine} attempt=${attempt}`)
  const page = await context.newPage()
  console.log(`[jd-playwright] newPage done id=${sessionId} engine=${browserEngine} attempt=${attempt}`)
  return { context, page }
}

async function openSessionPage(sessionId) {
  if (Date.now() - lastBootstrapFailAt < BOOTSTRAP_COOLDOWN_MS) {
    throw new Error('浏览器启动冷却中，请 60s 后重试')
  }
  try {
    return await createSessionPage(sessionId, 1)
  } catch (e) {
    lastBootstrapFailAt = Date.now()
    console.warn(`[jd-playwright] newPage failed id=${sessionId}:`, e.message)
    if (browserEngine === 'chromium' && (await switchToFirefox())) {
      lastBootstrapFailAt = 0
      return await createSessionPage(sessionId, 2)
    }
    throw e
  }
}

async function setupPageRouting(page) {
  await page.route('**/*', (route) => {
    const type = route.request().resourceType()
    if (type === 'media' || type === 'font') {
      route.abort()
    } else {
      route.continue()
    }
  })
}

function cleanupSession(sessionId) {
  const s = sessions.get(sessionId)
  if (!s) return
  sessions.delete(sessionId)
  s.page?.close().catch(() => {})
}

setInterval(() => {
  const now = Date.now()
  for (const [id, s] of sessions.entries()) {
    if (now - s.createdAt > SESSION_TTL_MS) cleanupSession(id)
  }
}, 60000)

async function findSliderHandle(page) {
  for (const sel of SLIDER_HANDLE_SELECTORS) {
    const el = await page.$(sel)
    if (el && await el.isVisible().catch(() => false)) return el
  }
  return null
}

async function findBestCaptchaTarget(page) {
  const candidates = []
  const seen = new Set()

  for (const sel of [...CAPTCHA_PANEL_SELECTORS, ...CAPTCHA_FALLBACK_SELECTORS]) {
    const elements = await page.$$(sel)
    for (const el of elements) {
      if (!el || seen.has(el)) continue
      seen.add(el)
      if (!(await el.isVisible().catch(() => false))) continue
      const box = await el.boundingBox()
      if (!box || box.width < 120 || box.height < 80) continue
      if (box.width > 1100 || box.height > 900) continue
      candidates.push({ el, box, sel })
    }
  }

  if (!candidates.length) return null

  candidates.sort((a, b) => {
    const score = (c) => {
      let s = 0
      if (c.box.width >= 250 && c.box.width <= 720) s += 30
      if (c.box.height >= 180 && c.box.height <= 620) s += 20
      if (c.sel.includes('JDJRV') || c.sel.includes('jcap') || c.sel.includes('click')) s += 15
      s -= Math.max(0, c.box.width - 720) / 20
      return s
    }
    return score(b) - score(a)
  })

  return candidates[0]
}

async function findCaptchaBox(page) {
  return findBestCaptchaTarget(page)
}

async function findConfirmButton(page) {
  for (const sel of CONFIRM_BUTTON_SELECTORS) {
    const el = await page.$(sel)
    if (el && await el.isVisible().catch(() => false)) return el
  }
  return null
}

async function findRefreshButton(page) {
  for (const sel of REFRESH_BUTTON_SELECTORS) {
    const el = await page.$(sel)
    if (el && await el.isVisible().catch(() => false)) return el
  }
  return null
}

async function clickCaptchaRefresh(page) {
  const btn = await findRefreshButton(page)
  if (!btn) return false
  await btn.click()
  await page.waitForTimeout(600)
  return true
}

function looksLikeTrackJson(text) {
  return text && (text.includes('traceAllVoList') || text.includes('rawWaybillCode'))
}

async function waitForTrackJson(session, timeoutMs = 15000) {
  const start = Date.now()
  while (Date.now() - start < timeoutMs) {
    if (session.trackJson) return session.trackJson
    await session.page.waitForTimeout(300)
  }
  return session.trackJson
}

async function waitForBootstrap(session, timeoutMs = 90000) {
  const start = Date.now()
  while (Date.now() - start < timeoutMs) {
    if (session.bootstrapError) throw new Error(session.bootstrapError)
    if (!session.bootstrapping) return true
    await new Promise(r => setTimeout(r, 300))
  }
  return !session.bootstrapping
}

async function waitForPageReady(session, timeoutMs = 45000) {
  const start = Date.now()
  while (Date.now() - start < timeoutMs) {
    if (session.bootstrapError) throw new Error(session.bootstrapError)
    if (session.pageError) throw new Error(session.pageError)
    if (session.pageReady) return true
    await new Promise(r => setTimeout(r, 200))
  }
  if (session.bootstrapError) throw new Error(session.bootstrapError)
  if (session.pageError) throw new Error(session.pageError)
  return !!session.pageReady
}

async function bootstrapSession(session, trackingNo, t0) {
  await acquireBootstrapSlot()
  try {
    const gate = canLaunchBrowser()
    if (!gate.ok) {
      throw new Error(gate.reason)
    }
    const bootstrapWork = async () => {
      const { context, page } = await openSessionPage(session.id)

      session.context = context
      session.page = page
      session.bootstrapping = false

      page.on('response', async (response) => {
        try {
          const url = response.url().toLowerCase()
          if (!url.includes('track') && !url.includes('trace') && !url.includes('pin')) return
          const text = await response.text()
          if (looksLikeTrackJson(text)) {
            session.trackJson = text
            session.verified = true
          }
        } catch (_) {}
      })

      session.navigating = true
      const url = `https://www.jdl.com/orderSearch/?waybillCodes=${encodeURIComponent(trackingNo)}`
      page.goto(url, { waitUntil: 'commit', timeout: 60000 })
        .then(async () => {
          await setupPageRouting(page).catch(() => {})
          session.pageReady = true
          session.navigating = false
          console.log(`[jd-playwright] goto ok ${Date.now() - t0}ms id=${session.id}`)
        })
        .catch(async (e) => {
          const partial = page.url().includes('jdl.com')
          if (partial) {
            await setupPageRouting(page).catch(() => {})
            session.pageReady = true
            session.navigating = false
            console.warn(`[jd-playwright] goto soft-ok ${Date.now() - t0}ms id=${session.id} url=${page.url()}`)
            return
          }
          session.pageError = e.message || '页面加载失败'
          session.navigating = false
          console.error(`[jd-playwright] goto fail ${Date.now() - t0}ms id=${session.id}`, e.message)
        })
    }

    await withTimeout(bootstrapWork(), 90000, 'bootstrap')
  } finally {
    releaseBootstrapSlot()
  }
}

async function waitForCaptchaReady(page, timeoutMs = 3500) {
  const start = Date.now()
  while (Date.now() - start < timeoutMs) {
    const target = await findBestCaptchaTarget(page)
    if (target) return target
    await page.waitForTimeout(150)
  }
  return null
}

async function buildCaptchaPayload(page, session) {
  const captcha = await findCaptchaBox(page)
  const handle = await findSliderHandle(page)
  let screenshotBase64
  let captchaBox = null
  let captchaType = 'click'
  let imageWidth = null
  let imageHeight = null

  if (handle) captchaType = 'slider'

  if (captcha) {
    screenshotBase64 = (await captcha.el.screenshot({ type: 'jpeg', quality: 82 })).toString('base64')
    captchaBox = captcha.box
    session.clickTargetBox = captcha.box
    imageWidth = Math.round(captcha.box.width)
    imageHeight = Math.round(captcha.box.height)
  } else {
    screenshotBase64 = (await page.screenshot({ type: 'jpeg', quality: 80 })).toString('base64')
    session.clickTargetBox = null
  }

  const handleBox = handle ? await handle.boundingBox() : null

  return {
    success: true,
    captchaType,
    screenshot: screenshotBase64,
    screenshotFormat: 'jpeg',
    captchaBox,
    imageWidth,
    imageHeight,
    sliderBox: captchaBox,
    handleBox,
    verified: session.verified,
    hasTrack: !!session.trackJson
  }
}

app.get('/health', (_req, res) => {
  const mem = readMemAvailableKb()
  const gate = canLaunchBrowser()
  res.json({
    ok: true,
    sessions: sessions.size,
    browserReady: !!persistentContext,
    browserEngine,
    browserDisabled: BROWSER_DISABLED,
    memAvailableMb: mem > 0 ? Math.round(mem / 1024) : null,
    canLaunchBrowser: gate.ok,
    version: 'click-captcha-v8.9-mem-guard'
  })
})

app.post('/sessions', (req, res) => {
  const trackingNo = req.body?.trackingNo
  if (!trackingNo) {
    return res.status(400).json({ success: false, message: 'trackingNo required' })
  }

  const gate = canLaunchBrowser()
  if (!gate.ok) {
    console.warn('[jd-playwright] reject session:', gate.reason)
    return res.status(503).json({ success: false, message: gate.reason })
  }

  const sessionId = uuidv4().replace(/-/g, '')
  const t0 = Date.now()

  const session = {
    id: sessionId,
    context: null,
    page: null,
    trackingNo,
    trackJson: null,
    verified: false,
    captchaBox: null,
    clickTargetBox: null,
    createdAt: Date.now(),
    bootstrapping: true,
    bootstrapError: null,
    pageReady: false,
    pageError: null,
    navigating: false
  }

  sessions.set(sessionId, session)
  console.log(`[jd-playwright] POST /sessions instant ${Date.now() - t0}ms id=${sessionId}`)

  res.json({
    success: true,
    sessionId,
    trackingNo,
    needsCaptcha: true,
    pendingCaptcha: true
  })

  bootstrapSession(session, trackingNo, t0).catch((e) => {
    session.bootstrapError = e.message || '启动浏览器失败'
    session.bootstrapping = false
    session.page?.close().catch(() => {})
    console.error(`[jd-playwright] bootstrap failed id=${sessionId}`, e.message)
  })
})

app.get('/sessions/:id/captcha', async (req, res) => {
  const session = sessions.get(req.params.id)
  if (!session) return res.status(404).json({ success: false, message: '会话不存在或已过期' })

  try {
    if (session.bootstrapError) {
      return res.status(500).json({ success: false, message: session.bootstrapError })
    }
    if (session.bootstrapping) {
      const booted = await waitForBootstrap(session, 90000)
      if (!booted) {
        return res.json({ success: true, pending: true, message: '正在启动浏览器' })
      }
    }
    if (session.bootstrapError) {
      return res.status(500).json({ success: false, message: session.bootstrapError })
    }
    const ready = await waitForPageReady(session, 40000)
    if (!ready) {
      return res.json({ success: true, pending: true, message: '页面加载中' })
    }
    const target = await waitForCaptchaReady(session.page, 10000)
    if (!target) {
      return res.json({ success: true, pending: true, message: '验证码加载中' })
    }
    const payload = await buildCaptchaPayload(session.page, session)
    session.captchaBox = payload.captchaBox
    res.json(payload)
  } catch (e) {
    res.status(500).json({ success: false, message: e.message })
  }
})

app.post('/sessions/:id/refresh', async (req, res) => {
  const session = sessions.get(req.params.id)
  if (!session) return res.status(404).json({ success: false, message: '会话不存在或已过期' })

  try {
    const clicked = await clickCaptchaRefresh(session.page)
    if (clicked) {
      await waitForCaptchaReady(session.page, 2500)
    } else {
      await session.page.reload({ waitUntil: 'domcontentloaded', timeout: 20000 }).catch(() => {})
      await waitForCaptchaReady(session.page, 3000)
    }
    session.trackJson = null
    session.verified = false
    const payload = await buildCaptchaPayload(session.page, session)
    session.captchaBox = payload.captchaBox
    res.json({ ...payload, refreshed: true })
  } catch (e) {
    res.status(500).json({ success: false, message: e.message })
  }
})

app.post('/sessions/:id/verify', async (req, res) => {
  const session = sessions.get(req.params.id)
  if (!session) return res.status(404).json({ success: false, message: '会话不存在或已过期' })

  const clicks = Array.isArray(req.body?.clicks) ? req.body.clicks : []
  const submit = req.body?.submit === true
  const offsetX = Number(req.body?.offsetX ?? 0)

  try {
    const captcha = await findCaptchaBox(session.page)
    const box = session.clickTargetBox || captcha?.box
    session.captchaBox = box

    if (clicks.length > 0 && box) {
      for (const click of clicks) {
        const rx = Number(click.x)
        const ry = Number(click.y)
        if (Number.isNaN(rx) || Number.isNaN(ry)) continue
        const absX = box.x + rx * box.width
        const absY = box.y + ry * box.height
        await session.page.mouse.click(absX, absY)
        await session.page.waitForTimeout(300)
      }
    } else if (clicks.length > 0 && !box) {
      return res.json({ success: false, message: '未找到验证码区域，请刷新重试' })
    } else if (offsetX > 0) {
      const handle = await findSliderHandle(session.page)
      if (!handle) {
        return res.json({ success: false, message: '未找到验证码元素，请刷新重试' })
      }
      const handleBox = await handle.boundingBox()
      if (!handleBox) {
        return res.json({ success: false, message: '验证码不可见' })
      }
      const startX = handleBox.x + handleBox.width / 2
      const startY = handleBox.y + handleBox.height / 2
      await session.page.mouse.move(startX, startY)
      await session.page.mouse.down()
      await session.page.mouse.move(startX + offsetX, startY, { steps: 25 })
      await session.page.mouse.up()
    } else {
      return res.status(400).json({ success: false, message: '请提供点击坐标或滑块偏移' })
    }

    if (submit) {
      const confirmBtn = await findConfirmButton(session.page)
      if (confirmBtn) await confirmBtn.click()
    }

    await session.page.waitForTimeout(submit ? 2000 : 500)

    const trackJson = await waitForTrackJson(session, submit ? 12000 : 3000)
    if (trackJson) {
      session.verified = true
      return res.json({ success: true, verified: true, hasTrack: true, captchaType: clicks.length ? 'click' : 'slider' })
    }

    res.json({
      success: true,
      verified: session.verified,
      hasTrack: false,
      captchaType: clicks.length ? 'click' : 'slider',
      message: submit
        ? '验证可能未通过，请重新点选相同物品后提交'
        : '已记录点击，请继续点选相同物品'
    })
  } catch (e) {
    res.status(500).json({ success: false, message: e.message })
  }
})

app.get('/sessions/:id/result', async (req, res) => {
  const session = sessions.get(req.params.id)
  if (!session) return res.status(404).json({ success: false, message: '会话不存在或已过期' })

  try {
    const trackJson = await waitForTrackJson(session, 3000)
    if (!trackJson) {
      return res.json({ success: false, message: '暂无轨迹数据，请先完成验证码' })
    }
    res.json({ success: true, trackJson, trackingNo: session.trackingNo })
  } catch (e) {
    res.status(500).json({ success: false, message: e.message })
  }
})

app.delete('/sessions/:id', (req, res) => {
  cleanupSession(req.params.id)
  res.json({ success: true })
})

async function warmupBrowser() {
  try {
    const { page } = await openSessionPage('warmup')
    await page.goto('about:blank', { timeout: 15000 })
    await page.close()
    console.log(`[jd-playwright] pre-warm ok engine=${browserEngine}`)
  } catch (e) {
    if (browserEngine === 'chromium' && (await switchToFirefox())) {
      const { page } = await openSessionPage('warmup')
      await page.goto('about:blank', { timeout: 15000 })
      await page.close()
      console.log('[jd-playwright] pre-warm ok engine=firefox (fallback)')
      return
    }
    throw e
  }
}

async function bootstrap() {
  app.listen(PORT, () => {
    console.log(`[jd-playwright] listening on :${PORT} (lazy browser, SKIP_WARMUP=${SKIP_WARMUP})`)
    if (!SKIP_WARMUP) {
      warmupBrowser().catch((e) => {
        console.warn('[jd-playwright] browser pre-warm failed:', e.message)
      })
    }
  })
}

process.on('SIGINT', async () => {
  for (const id of [...sessions.keys()]) cleanupSession(id)
  await resetBrowser()
  process.exit(0)
})

bootstrap()
