// Browser smoke tests against the built console with deterministic mocked HTTP APIs.
// Build first: npm --prefix ui run build
// Run: PLAYWRIGHT_MODULE=<path to playwright or @playwright/test> node ui/tests/forms-smoke.cjs
const { chromium } = require(process.env.PLAYWRIGHT_MODULE || '@playwright/test')
const assert = require('node:assert/strict')
const fs = require('node:fs/promises')
const path = require('node:path')

async function main() {
  const browser = await chromium.launch({ executablePath: process.env.CHROME_PATH || 'C:\\Program Files\\Google\\Chrome\\Application\\chrome.exe', headless: true })
  const context = await browser.newContext({ viewport: { width: 1365, height: 900 }, timezoneId: 'Asia/Shanghai' })
  const page = await context.newPage()
  const errors = []
  page.on('pageerror', error => errors.push(error.message))
  const fields = [
    { id: 'heading', type: 'HEADING', label: '报名信息', required: false, options: [] },
    { id: 'name', type: 'TEXT', label: '你的姓名', required: true, options: [], min: 2, max: 30 },
    { id: 'topics', type: 'CHECKBOX', label: '兴趣方向', required: true, options: ['模型接入', '表单设计'] },
    { id: 'number', type: 'NUMBER', label: '使用人数', required: true, options: [], min: 1, max: 10 },
    { id: 'date', type: 'DATE', label: '预约日期', required: false, options: [] },
  ]
  let form = { id: 1, title: '团队需求收集', description: '请告诉我们你的需求', onePerUser: true, fields, status: 'PUBLISHED', publishedVersion: 1 }
  let submitted = null
  let rejectSubmit = false
  let role = 'USER'
  await context.route('http://ainexus.test/**', async route => {
    const request = route.request()
    const url = new URL(request.url())
    const body = request.postDataJSON()
    const json = data => route.fulfill({ json: data })
    if (url.pathname.startsWith('/api/')) {
      const p = url.pathname
      if (p === '/api/auth/me') return json({ username: 'tester', role })
      if (p === '/api/auth/login') return json({ username: 'tester', role, token: 'test-token' })
      if (p === '/api/auth/login-options') return json({ passwordEnabled: true, githubEnabled: false, casEnabled: false })
      if (p.includes('advertisement') || p.includes('/ads')) return json({ contact: { type: 'EMAIL', value: '' }, slots: [] })
      if (p.endsWith('/release-notes')) return json([])
      if (p === '/api/console/forms') return json([form])
      if (p === '/api/console/forms/1') return json({ ...form, alreadySubmitted: false })
      if (p === '/api/console/forms/1/submissions') {
        if (rejectSubmit) return route.fulfill({ status: 409, json: { error: { message: '表单版本已更新，请重新加载。' } } })
        submitted = body
        return json({ id: 1 })
      }
      if (p === '/api/admin/forms' && request.method() === 'GET') return json([form])
      if (p === '/api/admin/forms' && request.method() === 'POST') { form = { ...body, id: 2, status: 'DRAFT', publishedVersion: null }; return json(form) }
      if (/\/api\/admin\/forms\/\d+$/.test(p)) {
        if (request.method() === 'PUT') form = { ...form, ...body }
        return json(form)
      }
      if (p.endsWith('/submissions/export')) return route.fulfill({ body: '\uFEFFsubmission_id,field_label,answer\r\n1,旧题目,历史答案\r\n', contentType: 'text/csv' })
      if (/\/submissions\/\d+$/.test(p)) return json({ id: 1, username: 'tester', version: 1, submittedAt: '2026-12-01T02:00:00Z', fields: [{ id: 'old', type: 'TEXT', label: '旧题目', required: false, options: [] }], answers: { old: '历史答案' } })
      if (p.endsWith('/submissions')) return json({ items: [{ id: 1, username: 'tester', version: 1, submittedAt: '2026-12-01T02:00:00Z' }], total: 1 })
      if (p.endsWith('/publish')) { form = { ...form, status: 'PUBLISHED', publishedVersion: (form.publishedVersion || 0) + 1 }; return json(form) }
      if (p.endsWith('/close')) { form = { ...form, status: 'CLOSED' }; return json(form) }
      if (p.endsWith('/overview')) return json({ gateway: {}, userGroups: [], channels: [], usage: {tokens: 0, requests: 0, totalActiveUsers: 0}, history: [] })
      return json([])
    }
    const relative = url.pathname === '/' ? 'index.html' : url.pathname.slice(1)
    const root = path.resolve(__dirname, '../dist')
    const filename = path.resolve(root, relative)
    if (!filename.startsWith(root + path.sep)) return route.abort()
    const contentType = filename.endsWith('.js') ? 'application/javascript' : filename.endsWith('.css') ? 'text/css' : 'text/html'
    try { await route.fulfill({ body: await fs.readFile(filename), contentType }) } catch { await route.abort() }
  })
  await page.goto('http://ainexus.test/#form=1')
  await page.getByPlaceholder('输入用户名').fill('tester')
  await page.getByPlaceholder('输入密码').fill('test-password')
  await page.getByRole('button', { name: '登录控制台' }).click()
  await page.getByRole('heading', { name: '团队需求收集' }).waitFor()
  await page.getByLabel('你的姓名').fill('测试用户')
  await page.getByLabel('使用人数').fill('3')
  await page.getByRole('button', { name: '提交答案' }).click()
  await page.getByText('请选择：兴趣方向', { exact: true }).waitFor()
  assert.equal(submitted, null)
  await page.getByLabel('模型接入', { exact: true }).check()
  await page.getByLabel('预约日期').fill('2026-12-02')
  await page.getByRole('button', { name: '提交答案' }).click()
  await page.getByText('提交成功', { exact: true }).waitFor()
  assert.deepEqual(submitted, { version: 1, answers: { name: '测试用户', topics: ['模型接入'], number: 3, date: '2026-12-02' } })
  console.log('PASS login-required shared link, all rendered inputs, checkbox validation, typed submission')
  rejectSubmit = true
  await page.reload()
  await page.getByLabel('你的姓名').fill('测试用户')
  await page.getByLabel('模型接入', { exact: true }).check()
  await page.getByLabel('使用人数').fill('2')
  await page.getByRole('button', { name: '提交答案' }).click()
  await page.getByRole('button', { name: '加载最新表单' }).waitFor()
  console.log('PASS stale-version recovery')
  await page.getByRole('button', { name: '返回表单列表' }).click()
  await page.getByRole('button', { name: '填写：团队需求收集' }).click()
  await page.goBack()
  await page.getByRole('heading', { name: '待填写表单' }).waitFor()
  await page.setViewportSize({ width: 390, height: 844 })
  assert.equal(await page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth), true, 'mobile console should not overflow')
  console.log('PASS shared-link browser history and mobile list')
  role = 'ADMIN'
  await page.evaluate(() => localStorage.setItem('ainexus.console.role', 'ADMIN'))
  await page.goto('http://ainexus.test/')
  await page.setViewportSize({ width: 1365, height: 900 })
  await page.getByRole('button', { name: '表单管理', exact: true }).click()
  await page.getByRole('button', { name: '新建表单' }).first().click()
  await page.getByLabel('表单标题', { exact: true }).fill('新建需求表')
  await page.getByRole('button', { name: '添加题目', exact: true }).click()
  await page.getByLabel('题目文字', { exact: true }).fill('你的建议')
  await page.getByRole('button', { name: '预览草稿' }).click()
  await page.getByRole('dialog').getByLabel('你的建议').waitFor()
  await page.getByRole('dialog').getByRole('button', { name: /关闭|close/i }).first().click()
  await page.getByRole('button', { name: '保存草稿', exact: true }).click()
  await page.getByText('草稿已保存。', { exact: true }).waitFor()
  await page.getByRole('button', { name: '发布表单', exact: true }).click()
  await page.getByRole('dialog').getByRole('button', { name: /发布/ }).click()
  await page.getByRole('button', { name: '关闭收集', exact: true }).waitFor()
  assert.equal(form.title, '新建需求表')
  assert.equal(form.fields[0].label, '你的建议')
  assert.equal(form.status, 'PUBLISHED')
  console.log('PASS admin create, add/edit field, preview, save and publish')
  await page.getByLabel('表单标题', { exact: true }).fill('尚未保存的标题')
  await page.getByRole('button', { name: '用户反馈', exact: true }).click()
  await page.getByRole('dialog').getByRole('button', { name: '取消', exact: true }).click()
  await page.getByLabel('表单标题', { exact: true }).waitFor()
  assert.equal(await page.getByLabel('表单标题', { exact: true }).inputValue(), '尚未保存的标题')
  await page.getByRole('button', { name: '切换用户端', exact: true }).click()
  await page.getByRole('dialog').getByRole('button', { name: '取消', exact: true }).click()
  await page.getByLabel('表单标题', { exact: true }).waitFor()
  console.log('PASS unsaved-change guard for admin navigation and workspace switch')
  await page.getByRole('button', { name: '返回表单列表', exact: true }).click()
  await page.getByRole('dialog').getByRole('button', { name: '放弃改动', exact: true }).click()
  await page.getByRole('button', { name: '答卷记录', exact: true }).first().click()
  await page.getByRole('button', { name: '查看答卷', exact: true }).click()
  await page.getByRole('dialog').getByText('旧题目', { exact: true }).waitFor()
  await page.getByRole('dialog').getByText('历史答案', { exact: true }).waitFor()
  await page.getByRole('dialog').getByRole('button', { name: /关闭|close/i }).first().click()
  const downloadPromise = page.waitForEvent('download')
  await page.getByRole('button', { name: '导出 CSV', exact: true }).click()
  const download = await downloadPromise
  assert.equal(download.suggestedFilename(), 'form-2-submissions.csv')
  console.log('PASS historical answer detail and CSV download')
  assert.deepEqual(errors, [], 'no uncaught browser errors')
  await browser.close()
}
main().catch(error => { console.error(error); process.exit(1) })
