// Run after building the UI, with PLAYWRIGHT_MODULE and CHROME_PATH as in forms-smoke.cjs.
const { chromium } = require(process.env.PLAYWRIGHT_MODULE || '@playwright/test')
const assert = require('node:assert/strict')
const fs = require('node:fs/promises')
const path = require('node:path')

async function checkLoginLink(page, button) {
  const ratios = []
  for (const mode of ['normal', 'hover', 'focus']) {
    await page.mouse.move(0, 0)
    if (mode === 'normal') await button.blur()
    if (mode === 'hover') await button.hover()
    if (mode === 'focus') {
      await page.keyboard.press('Tab')
      await button.focus()
      assert.ok(await button.evaluate(el => el.matches(':focus-visible')))
    }
    const ratio = await button.evaluate(async el => {
      await Promise.all(el.getAnimations({ subtree: true }).map(animation => animation.finished))
      function luminance(css) {
        const rgb = css.match(/[\d.]+/g).map(Number)
        if (rgb.length === 4 && rgb[3] !== 1) throw Error(`Expected opaque color, got ${css}`)
        const [r, g, b] = rgb.map(n => n / 255).map(v => v <= 0.04045 ? v / 12.92 : ((v + 0.055) / 1.055) ** 2.4)
        return 0.2126 * r + 0.7152 * g + 0.0722 * b
      }
      const text = luminance(getComputedStyle(el.querySelector('span') || el).color)
      const bg = luminance(getComputedStyle(el).backgroundColor)
      return (Math.max(text, bg) + 0.05) / (Math.min(text, bg) + 0.05)
    })
    assert.ok(ratio >= 4.5, `Login link contrast too low in ${mode} mode: ${ratio}`)
    ratios.push(ratio.toFixed(2))
  }
  console.log('PASS', await button.innerText(), 'normal/hover/focus contrast', ratios.join('/'))
}

async function main() {
  const browser = await chromium.launch({ executablePath: process.env.CHROME_PATH || 'C:\\Program Files\\Google\\Chrome\\Application\\chrome.exe', headless: true })
  try {
    const page = await browser.newPage()
    page.setDefaultTimeout(6000)
    const errors = []
    page.on('pageerror', error => errors.push(error.message))
    const root = path.resolve(__dirname, '../dist')
    const home = 'https://ainexus.test/'
    let settings = { casServerUrl: '', publicBaseUrl: '', legacyBoundGithubOnly: false }
    let saves = 0
    const casLogin = 'https://sso.example.com/cas/login?service=' + encodeURIComponent(home + 'api/auth/cas/callback')
    const pendingCookie = 'ainexus_cas_pending=1; Path=/api/auth/cas/callback; HttpOnly; Secure; SameSite=Lax; Max-Age=600'
    await page.route(casLogin, route => route.fulfill({
      contentType: 'text/html', body: `<script>location.replace('${home}api/auth/cas/callback?ticket=ST-test')</script>`
    }))
    await page.route(home + '**', async route => {
      const req = route.request()
      const p = new URL(req.url()).pathname
      const json = data => route.fulfill({ json: data })
      if (p === '/api/auth/login-options') return json(settings)
      if (p === '/api/admin/login-settings') {
        if (req.method() === 'PUT') {
          saves++
          settings = { ...req.postDataJSON(), legacyBoundGithubOnly: false }
        }
        return json(settings)
      }
      if (p === '/api/auth/cas/authorize') return route.fulfill({
        headers: { 'Set-Cookie': pendingCookie }, json: { authorizationUrl: casLogin },
      })
      if (p === '/api/auth/cas/callback') {
        if (!new URL(req.url()).searchParams.get('ticket')) return route.fulfill({
          headers: { 'Set-Cookie': pendingCookie },
          contentType: 'text/html', body: `<script>location.replace('${casLogin}')</script>`,
        })
        assert.equal(new URL(req.url()).search, '?ticket=ST-test')
        assert.match((await req.headerValue('cookie')) || '', /ainexus_cas_pending=1/)
        return route.fulfill({
          headers: { 'Set-Cookie': 'ainexus_cas_session=test; Path=/api/auth/cas/session; HttpOnly; Secure; SameSite=Strict' },
          contentType: 'text/html', body: `<script>location.replace('/#cas_login=success')</script>`,
        })
      }
      if (p === '/api/auth/cas/session' && req.method() === 'POST') {
        if (!(await req.headerValue('cookie'))?.includes('ainexus_cas_session=test')) {
          return route.fulfill({ status: 401, json: { error: { message: '统一认证会话已过期，请重新登录' } } })
        }
        return route.fulfill({
          headers: { 'Set-Cookie': 'ainexus_cas_session=; Path=/api/auth/cas/session; Secure; HttpOnly; Max-Age=0' },
          json: { username: 'alice', role: 'USER', token: 'test' },
        })
      }
      if (p === '/api/console/models') return json({ models: [], baseUrl: home + 'v1' })
      if (p === '/api/auth/login') return json({ username: 'admin', role: 'ADMIN', token: 'admin-token' })
      if (p.endsWith('/overview')) return json({ gateway: {}, userGroups: [], channels: [], usage: { tokens: 0, requests: 0, totalActiveUsers: 0 }, history: [] })
      if (p.endsWith('/ads')) return json({ contact: { type: 'EMAIL', value: '' }, slots: [] })
      if (p === '/api/console/forms/1') return json({ id: 1, title: '认证测试表单', status: 'PUBLISHED', fields: [], publishedVersion: 1 })
      if (p.startsWith('/api/')) return json([])
      const filename = path.resolve(root, p === '/' ? 'index.html' : p.slice(1))
      if (!filename.startsWith(root + path.sep)) return route.abort()
      const contentType = filename.endsWith('.js') ? 'application/javascript' : filename.endsWith('.css') ? 'text/css' : 'text/html'
      try { await route.fulfill({ body: await fs.readFile(filename), contentType }) } catch { await route.abort() }
    })

    const button = name => page.getByRole('button', { name, exact: true })
    for (const mask of [1, 2, 3, 5, 6, 7, 4]) {
      Object.assign(settings, { passwordEnabled: !!(mask & 1), githubEnabled: !!(mask & 2), casEnabled: !!(mask & 4) })
      await page.goto(home)
      await page.locator('.login-panel form, .login-panel .github-login-entry').first().waitFor()
      assert.equal(await page.getByPlaceholder('输入密码').isVisible(), settings.passwordEnabled)
      assert.equal(await page.getByText('通过 GitHub 继续').isVisible(), settings.githubEnabled)
      assert.equal(await page.getByText('统一认证登录').isVisible(), settings.casEnabled)
      assert.equal(await button('管理员登录').isVisible(), !settings.passwordEnabled)
    }
    console.log('PASS all seven login method combinations')
    await checkLoginLink(page, button('管理员登录'))
    await button('管理员登录').click()
    await checkLoginLink(page, button('返回登录'))
    await button('返回登录').click()
    await page.getByText('统一认证登录').waitFor()
    await button('管理员登录').click()
    await page.getByPlaceholder('输入用户名').fill('admin')
    await page.getByPlaceholder('输入密码').fill('test')
    await button('登录控制台').click()
    await button('系统设置').click()
    const section = page.locator('.login-settings')
    const toggle = name => section.locator('.el-switch').filter({ has: page.getByRole('switch', { name, exact: true }) }).click()
    await toggle('统一认证')
    await button('保存登录方式').click()
    await page.getByText('请至少启用一种登录方式').waitFor()
    assert.equal(saves, 0)
    await toggle('账号密码')
    await toggle('GitHub')
    await toggle('统一认证')
    await section.getByPlaceholder('https://sso.example.com/cas').fill('https://sso.example.com/cas')
    await section.getByPlaceholder('https://ai.example.com').fill('https://ai.example.com')
    assert.equal(await section.locator('code').innerText(), 'https://ai.example.com/api/auth/cas/callback')
    await button('保存登录方式').click()
    await page.getByText('登录方式已保存并即时生效').waitFor()
    assert.equal(saves, 1)
    assert.deepEqual(settings, { passwordEnabled: true, githubEnabled: true, casEnabled: true, casServerUrl: 'https://sso.example.com/cas', publicBaseUrl: 'https://ai.example.com', legacyBoundGithubOnly: false })
    console.log('PASS administrator recovery, validation and saving independent switches')
    await page.evaluate(() => localStorage.clear())
    await page.setViewportSize({ width: 390, height: 844 })
    await page.goto(home + '?test=0#cas_login=success')
    await page.getByText('统一认证会话已过期，请重新登录').waitFor()
    await page.goto(home + 'api/auth/cas/callback', { waitUntil: 'commit' })
    await page.getByRole('heading', { name: '模型广场', exact: true }).last().waitFor()
    assert.equal(await page.evaluate(() => localStorage.getItem('ainexus.console.username')), 'alice')
    assert.equal(page.url(), home)
    console.log('PASS direct callback starts CAS login and enters the console without a prior login button click')
    await page.evaluate(() => localStorage.clear())
    await page.context().clearCookies()
    await page.goto(home + '?test=1#form=1')
    await page.getByText('统一认证登录').waitFor()
    assert.ok(await page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth))
    await page.getByText('统一认证登录').click()
    await page.getByRole('heading', { name: '认证测试表单' }).waitFor()
    assert.equal(new URL(page.url()).hash, '#form=1')
    assert.equal(await page.evaluate(() => localStorage.getItem('ainexus.console.username')), 'alice')
    assert.deepEqual(errors, [])
    console.log('PASS mobile CAS login and return to shared form')
  } finally { await browser.close() }
}

main().catch(error => { console.error(error); process.exitCode = 1 })
