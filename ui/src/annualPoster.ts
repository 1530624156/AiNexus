import { cityScene } from './annualCityRenderer'
import { format, percent, themes, type AnnualReport2026 } from './annualReportThemes'

export function annualPoster(r: AnnualReport2026) {
  const canvas = document.createElement('canvas')
  canvas.width = 1080
  canvas.height = 1920
  const c = canvas.getContext('2d')!,
    [, night, , light, accent] = themes[r.city.themeKey] || themes.other
  c.scale(2, 2)
  c.fillStyle = night
  c.fillRect(0, 0, 540, 960)
  c.save()
  c.translate(0, 185)
  c.beginPath()
  c.rect(0, 0, 540, 370)
  c.clip()
  cityScene(r).draw(c, 540, 370, 400, 0.6, 1)
  c.restore()
  function text(label: string, x: number, y: number, size: number, color = '#fff9ed', limit = 460) {
    c.font = `${size >= 20 ? 'bold' : ''} ${size}px sans-serif`
    c.fillStyle = color
    c.fillText(label, x, y, limit)
  }
  c.textAlign = 'center'
  text('✦    A I N E X U S    /    2 0 2 6    ✦', 270, 52, 13, accent)
  text(r.city.cityName, 270, 119, 54)
  text(r.city.personaTitle, 270, 163, 21, light)
  const s = r.summary
  ;[
    ['总 Token', format(s.totalTokens)],
    ['总请求', format(s.totalRequests)],
    ['活跃天数', String(s.activeDays)],
    ['缓存节省', percent(s.cacheHitRate)],
  ].forEach(([name, value], i) => {
    const x = 150 + 240 * (i % 2),
      y = 580 + 79 * Math.floor(i / 2)
    text(name, x, y, 13, light)
    text(value, x, y + 33, 25, '#fff', 214)
  })
  c.textAlign = 'left'
  text('M O D E L S    /    TOP 03', 48, 743, 13, accent)
  r.topModels
    .slice(0, 3)
    .forEach((m, i) => text(`0${i + 1}    ${m.model}    ·    ${format(m.requests)} 次`, 48, 778 + 31 * i, 17))
  text('@' + r.account.username, 48, 909, 20, '#fff', 272)
  c.strokeStyle = accent
  c.strokeRect(345, 881, 146, 42)
  text('AiNexus  2026', 362, 908, 16, accent)
  return canvas.toDataURL('image/png')
}
