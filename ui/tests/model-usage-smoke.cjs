// Run against the built UI with PLAYWRIGHT_MODULE and CHROME_PATH as in forms-smoke.cjs.
const { chromium } = require(process.env.PLAYWRIGHT_MODULE || '@playwright/test')
const assert = require('node:assert/strict')
const path = require('node:path')

async function main() {
  const browser = await chromium.launch({ executablePath: process.env.CHROME_PATH || 'C:\\Program Files\\Google\\Chrome\\Application\\chrome.exe' })
  try {
    const page = await browser.newPage({ timezoneId: 'Asia/Shanghai' })
    page.setDefaultTimeout(5000)
    const errors = []
    const queries = []
    const summaries = []
    const calendars = []
    page.on('pageerror', e => errors.push(e.message))
    const usage = [
      { appName: 'a', model: 'model-a', requests: 3, totalTokens: 10 },
      { appName: 'a', model: 'model-b', requests: 1, totalTokens: 40 },
      { appName: 'b', model: 'model-b', requests: 6, totalTokens: 0 },
    ]
    await page.addInitScript(() => {
      localStorage.setItem('ainexus.console.token', 'test-token')
      localStorage.setItem('ainexus.console.username', 'tester')
      localStorage.setItem('ainexus.console.role', 'USER')
    })
    await page.route('**/*', async route => {
      const url = new URL(route.request().url())
      if (url.hostname !== 'ainexus.test') return route.abort()
      const p = url.pathname
      const json = data => route.fulfill({ json: data })
      if (p === '/api/public/ads') return json({ contact: { type: 'EMAIL', value: '' }, slots: [] })
      if (p === '/api/auth/me') return json({ username: 'tester', role: 'USER' })
      if (p === '/api/console/models') return json({ models: [] })
      if (p === '/api/console/api-keys') return json([
        { appName: 'a', tokenMasked: 'sk-****1234', remark: '工作' },
        { appName: 'b', tokenMasked: 'sk-****5678' },
      ])
      if (p === '/api/console/usage/models') {
        queries.push(Object.fromEntries(url.searchParams))
        return json(url.searchParams.get('range') === 'month' ? [] : usage)
      }
      if (p === '/api/console/usage' || p === '/api/console/token-activity') {
        const params = Object.fromEntries(url.searchParams)
        const rows = usage.filter(row => params.range !== 'month' && (!params.apiKey || row.appName === params.apiKey)
          && (!params.model || row.model === params.model))
        const totalTokens = rows.reduce((sum, row) => sum + row.totalTokens, 0)
        const requests = rows.reduce((sum, row) => sum + row.requests, 0)
        if (p === '/api/console/usage') {
          summaries.push(params)
          return json({
            requests, errors: requests ? 1 : 0, totalTokens, inputTokens: totalTokens * 0.6, outputTokens: totalTokens * 0.2,
            cacheTokens: totalTokens * 0.2, cacheHitRate: totalTokens ? 25 : 0, apiKeys: ['a', 'b'], models: ['model-a', 'model-b'],
            quotas: [{ userGroup: '研发组', period: 'DAY', personalUsed: 300, personalQuota: 1000, personalRemaining: 700,
              groupUsed: 800, groupQuota: 4000, groupRemaining: 3200, dailyTotalGroupQuota: 6000, nextQuotaActivationTime: '18:00' }],
          })
        }
        calendars.push(params)
        return json({
          startDate: params.startDate ?? '2025-12-23', endDate: params.endDate ?? '2026-12-21',
          totalTokens, totalRequests: requests, activeDays: requests ? 1 : 0,
          days: requests ? [{ date: '2026-12-01', totalTokens, requests }] : [],
        })
      }
      if (p.startsWith('/api/')) return json([])
      return route.fulfill({ path: path.resolve(__dirname, '../dist', p === '/' ? 'index.html' : p.slice(1)) })
    })
    await page.goto('http://ainexus.test/')
    await page.getByRole('button', { name: '用量统计' }).click()
    const report = page.locator('.user-usage')
    const first = report.locator('tbody tr').first()
    const choose = async (selector, name) => {
      await report.locator(selector).click()
      await page.getByRole('option', { name, exact: true }).click()
    }
    await first.getByText('70.00%').waitFor()
    await report.locator('.key-select').getByText('全部 API Key', { exact: true }).waitFor()
    assert.equal(await first.locator('th').innerText(), 'model-b')
    await report.getByText('命中率 25.00%').waitFor()
    assert.deepEqual(await report.locator('dd').allTextContents(), ['50', '30', '10', '10', '10', '1'])
    await report.getByText('剩余 700 Token', { exact: true }).waitFor()
    await report.getByText('剩余 3,200 Token', { exact: true }).waitFor()
    await report.getByText(/下次追加 18:00/).waitFor()
    assert.equal(await report.locator('.calendar i').count(), 364)
    if (process.env.USAGE_SCREENSHOTS) await page.screenshot({ fullPage: true, path: path.join(process.env.USAGE_SCREENSHOTS, 'usage-all.png') })
    await choose('.key-select', '工作 · sk-****1234')
    await first.getByText('75.00%').waitFor()
    await choose('.model-select', 'model-a')
    await report.locator('dd').first().getByText('10', { exact: true }).waitFor()
    assert.deepEqual(summaries.at(-1), { range: 'all', apiKey: 'a', model: 'model-a' })
    assert.deepEqual(calendars.at(-1), summaries.at(-1))
    assert.equal(await report.locator('tbody tr').count(), 1)
    await first.getByText('75.00%').waitFor()
    await choose('.model-select', '全部模型')
    await report.getByText('Token 用量', { exact: true }).click()
    await first.getByText('80.00%').waitFor()
    await choose('.key-select', 'sk-****5678')
    await first.getByText('0.00%', { exact: true }).waitFor()
    await choose('.key-select', '全部 API Key')
    assert.deepEqual(queries, [{ range: 'all' }])
    await choose('.time-select', '本月')
    await report.getByText('所选时间内暂无模型用量').waitFor()
    await choose('.time-select', '自定义')
    for (const [label, value] of [['开始日期', '2026-12-01'], ['结束日期', '2026-12-07']]) {
      const input = report.getByPlaceholder(label)
      await input.fill(value)
      await input.press('Enter')
    }
    await first.getByText('80.00%').waitFor()
    await report.locator('.bars small').first().waitFor()
    assert.equal(await report.locator('.bars small').count(), 7)
    assert.deepEqual(queries.at(-1), { range: 'custom', startDate: '2026-12-01', endDate: '2026-12-07' })
    assert.deepEqual(summaries.at(-1), queries.at(-1))
    assert.deepEqual(calendars.at(-1), queries.at(-1))
    await report.locator('h2').click()
    for (const width of [1365, 390]) {
      await page.setViewportSize({ width, height: 850 })
      await page.waitForFunction(() => {
        const selected = document.querySelector('.user-usage .el-segmented__item.is-selected').getBoundingClientRect()
        const highlight = document.querySelector('.user-usage .el-segmented__item-selected').getBoundingClientRect()
        return Math.abs(selected.x - highlight.x) < 1 && Math.abs(selected.width - highlight.width) < 1
      })
      assert.ok(await report.evaluate(el => el.scrollWidth <= el.clientWidth && el.querySelector('.filters').scrollWidth <= el.clientWidth))
      if (process.env.USAGE_SCREENSHOTS) await page.screenshot({ fullPage: true, path: path.join(process.env.USAGE_SCREENSHOTS, `usage-${width}.png`) })
    }
    await report.getByRole('button', { name: '重置' }).click()
    await report.locator('.calendar').waitFor()
    assert.deepEqual(summaries.at(-1), { range: 'all' })
    assert.deepEqual(errors, [])
    console.log('PASS usage totals, model shares, quotas, activity, filters, date ranges, reset and responsive layout')
  } finally {
    await browser.close()
  }
}
main().catch(error => { console.error(error); process.exitCode = 1 })
