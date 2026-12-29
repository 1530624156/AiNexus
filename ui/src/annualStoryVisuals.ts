import { themes, hourOf, monthlyValues, format, familiesOf, type AnnualReport2026 } from './annualReportThemes'
import { cityScene } from './annualCityRenderer'
type C = CanvasRenderingContext2D
type Point = [number, number]
const tau = Math.PI * 2,
  gold = '#ffe8aa',
  white = '#f6f7ff'
const rand = (n: number) => Math.abs((Math.sin(n * 332.14) * 4582.134) % 1)
const polar = (a: number, r: number): Point => [280 + r * Math.sin(a), 280 - r * Math.cos(a)]
function line(c: C, points: Point[], color: string, width = 1, close = false) {
  c.beginPath()
  for (const point of points) c.lineTo(...point)
  if (close) c.closePath()
  c.strokeStyle = color
  c.lineWidth = width
  c.stroke()
}
function circle(c: C, x: number, y: number, r: number, color: string, width = 1, fill = false) {
  c.beginPath()
  c.arc(x, y, r, 0, tau)
  c.lineWidth = width
  c.strokeStyle = c.fillStyle = color
  if (fill) c.fill()
  else c.stroke()
}
function glow(c: C, x: number, y: number, r: number, color: string) {
  const g = c.createRadialGradient(x, y, 0, x, y, r)
  g.addColorStop(0, color)
  g.addColorStop(1, color.slice(0, 7) + '00')
  c.fillStyle = g
  c.fillRect(x - r, y - r, 2 * r, 2 * r)
}
function label(c: C, text: string, point: Point, size: number, color = white, limit = 200) {
  c.font = `600 ${size}px "Segoe UI",sans-serif`
  c.textAlign = 'center'
  c.textBaseline = 'middle'
  c.fillStyle = color
  c.fillText(text, ...point, limit)
}
// All charts use a 560-unit square so the same geometry prints at poster resolution.
export function radar(c: C, r: AnnualReport2026, t: number) {
  const [, , , primary, secondary] = themes[r.city.themeKey] || themes.other
  const axes = r.radar?.filter((a) => a?.label && Number.isFinite(a.score)).slice(0, 6) ?? []
  if (axes.length !== 6) {
    label(c, '六维画像暂未生成', [280, 280], 20)
    return
  }
  const hex = (radius: number) => axes.map((_, i) => polar((i * tau) / 6, radius))
  glow(c, 280, 280, 238 + 12 * Math.sin(t * 2), primary + '52')
  for (let i = 1; i <= 5; i++) line(c, hex(i * 38), primary + (i === 5 ? 'ae' : '55'), 1, true)
  hex(190).forEach((p) => line(c, [[280, 280], p], secondary + '66'))
  const points = axes.map((a, i) => {
    const k = Math.min(1, Math.max(0, t * 1.4 - i * 0.115))
    return polar((i * tau) / 6, 1.9 * Math.max(0, Math.min(100, a.score)) * (1 - (1 - k) ** 3 * Math.cos(k * 6)))
  })
  c.shadowBlur = 16
  c.shadowColor = primary
  line(c, points, white, 2, true)
  c.shadowBlur = 0
  const g = c.createLinearGradient(120, 100, 390, 460)
  g.addColorStop(0, primary + 'b5')
  g.addColorStop(1, secondary + '45')
  c.fillStyle = g
  c.fill()
  points.forEach(([x, y], i) => {
    glow(c, x, y, 18, gold + 'bb')
    circle(c, x, y, 5, gold, 1, true)
    const [u, v] = polar((i * tau) / 6, 234)
    label(c, axes[i].label, [u, v - 9], 17, white, 133)
    label(c, format(axes[i].score), [u, v + 16], 21, gold)
  })
}
export function curve(c: C, r: AnnualReport2026, t: number) {
  const values = monthlyValues(r),
    max = Math.max(1, ...values.map((v) => v ?? 0)),
    primary = (themes[r.city.themeKey] || themes.other)[3]
  for (let i = 0; i < 5; i++)
    line(
      c,
      [
        [38, 400 - i * 66],
        [522, 400 - i * 66],
      ],
      '#ffffff22',
    )
  let last: Point | undefined
  values.forEach((n, i) => {
    const x = 38 + i * 44
    label(c, `${i + 1}`, [x, 431], 15)
    if (n == null || t * 8 < i) {
      last = undefined
      return
    }
    const y = 400 - (264 * n) / max
    if (last) {
      const g = c.createLinearGradient(0, 137, 0, 410)
      g.addColorStop(0, primary + 'af')
      g.addColorStop(1, primary + '00')
      c.beginPath()
      c.moveTo(last[0], 400)
      c.lineTo(...last)
      c.lineTo(x, y)
      c.lineTo(x, 400)
      c.fillStyle = g
      c.fill()
      c.shadowBlur = 14
      c.shadowColor = primary
      line(c, [last, [x, y]], primary, 3)
      c.shadowBlur = 0
    }
    last = [x, y]
    circle(c, x, y, 5, n === max ? gold : white, 1, true)
    glow(c, x, y, 17, primary + 'ae')
    if (n === max) label(c, format(n), [Math.max(94, Math.min(466, x)), y - 28], 18, gold)
  })
  if (!values.some((v) => v != null)) label(c, '暂无月度记录', [280, 260], 18)
}
function clock(c: C, r: AnnualReport2026, t: number) {
  const peak = r.milestones.peakHour,
    values = Array.from({ length: 24 }, (_, i) => r.hourly.find((v) => v.hour === i)?.requests ?? 0),
    max = Math.max(1, ...values)
  const [, , , primary, secondary] = themes[r.city.themeKey] || themes.other
  glow(c, 280, 280, 268, primary + '46')
  for (const radius of [92, 99, 148, 190, 225, 231, 268])
    circle(c, 280, 280, radius, primary + (radius === 99 ? 'aa' : '40'))
  for (let i = 0; i < 120; i++)
    line(c, [polar((i * tau) / 120, 232), polar((i * tau) / 120, i % 5 ? 236 : 243)], i % 5 ? '#ffffff66' : gold)
  values.forEach((n, i) => {
    const a = (i * tau) / 24,
      high = i === peak,
      len = 108 + ((106 * n) / max) * Math.min(1, t * 1.7),
      color = high ? gold : i % 2 ? primary : secondary
    if (n > 0) {
      const g = c.createRadialGradient(280, 280, 103, 280, 280, len)
      g.addColorStop(0, color + '18')
      g.addColorStop(1, color)
      c.beginPath()
      c.arc(280, 280, len, a - Math.PI / 2 - 0.096, a - Math.PI / 2 + 0.096)
      c.arc(280, 280, 104, a - Math.PI / 2 + 0.096, a - Math.PI / 2 - 0.096, true)
      c.closePath()
      c.fillStyle = g
      c.fill()
      c.beginPath()
      c.arc(280, 280, len, a - Math.PI / 2 - 0.096, a - Math.PI / 2 + 0.096)
      c.strokeStyle = color
      c.lineWidth = 3
      c.shadowBlur = 12
      c.shadowColor = color
      c.stroke()
      c.shadowBlur = 0
    }
    label(c, String(i).padStart(2, '0'), polar(a, 254), high ? 18 : 13, high ? gold : white)
  })
  const a = t * 0.96
  line(c, [polar(a, 100), polar(a, 225)], '#fffbd6b5', 1.6)
  glow(c, ...polar(a, 225), 12, gold)
  label(c, '高峰时刻', [280, 252], 14, gold)
  label(c, hourOf(peak), [280, 287], 37)
  label(c, format(r.milestones.peakHourRequests, ' 次请求'), [280, 322], 14)
}
export function visual(r: AnnualReport2026, page: number) {
  const [, , , light, accent] = themes[r.city.themeKey] || themes.other
  const scene = page === 3 || page === 9 ? cityScene(r) : null
  const peak = r.daily.find((d) => d.date === r.milestones.peakDay?.date)
  return (c: C, t: number) => {
    c.clearRect(0, 0, 560, 560)
    if (page === 5) return clock(c, r, t)
    if (page === 8) return radar(c, r, t)
    if (page === 4) return curve(c, r, t)
    if (scene) {
      scene.draw(c, 560, 560, t * 1000, t * 0.18, 1, page === 3 ? peak : undefined)
    }
    if (page === 1 || page === 3) {
      const y = page === 3 ? 338 : 280
      for (let i = 0; i < 4; i++) {
        const k = (t * 0.38 + i / 4) % 1
        c.globalAlpha = 1 - k
        c.beginPath()
        c.ellipse(280, y, 268 * k, 82 * k, 0, 0, tau)
        c.strokeStyle = gold
        c.lineWidth = 2
        c.stroke()
      }
      c.globalAlpha = 1
      glow(c, 280, y, 180, accent + 'ab')
      glow(c, 280, y, 80, gold)
      line(
        c,
        [
          [280, 12],
          [280, y],
        ],
        gold,
        3,
      )
      line(
        c,
        [
          [280, 12],
          [280, y],
        ],
        gold + '44',
        12,
      )
    }
    if (page === 2 || page === 7) {
      for (let i = 0; i < 610; i++) {
        const color = [gold, light, accent][i % 3],
          a = t * 0.28 + rand(i) * tau
        if (page === 7) {
          const k = (rand(i + 900) + t * 0.45) % 1
          line(c, [polar(a, k * k * 270), polar(a, k * k * 330)], color + 'b0', k * 2 + 0.2)
        } else {
          const radius = 92 + (i % 3) * 52 + rand(i + 88) * 25 + 140 * Math.exp(-t * 3)
          const [x, y] = polar(a, radius)
          circle(c, x, 280 + (y - 280) * 0.73 + Math.sin(a * 2 + t) * 24, rand(i + 31) * 2 + 0.5, color, 1, true)
        }
      }
      glow(c, 280, 280, 140, light + 'b0')
      label(c, page === 2 ? 'TOKEN' : 'LATENCY', [280, 280], 20)
    }
    if (page === 6) {
      const models = r.topModels.slice(0, 5)
      familiesOf(r).forEach((f, i) => {
        circle(c, 280, 280, 60 + i * 33, f.color + '80')
        const [x, y] = polar(i * 1.31 + t * 0.13, 60 + i * 33)
        circle(c, x, y, 3, f.color, 1, true)
      })
      glow(c, 280, 280, 66, gold)
      circle(c, 280, 280, 15, white, 1, true)
      models.forEach((m, i) => {
        const [x, y] = polar((i * tau) / 5 + t * 0.26, 93 + i * 33),
          color = (themes[m.themeKey] || themes.other)[3]
        glow(c, x, y, 38, color + 'c0')
        circle(c, x, y, 14 - i, color, 1, true)
        circle(c, x - 3, y - 3, 4, white, 1, true)
        label(c, m.model, [Math.max(86, Math.min(474, x)), y + 28], 14, white, 164)
      })
    }
  }
}
export function sky(c: C, w: number, h: number, t: number, warmth: number) {
  c.clearRect(0, 0, w, h)
  c.globalAlpha = 0.85
  glow(c, w * 0.27, h * 0.47, w * 0.47, '#426ef647')
  glow(c, w * 0.76, h * 0.34, w * 0.39, '#9864ed45')
  c.globalAlpha = warmth
  glow(c, w * 0.37, h * 0.46, w * 0.48, '#ff95554d')
  c.globalAlpha = 1
  for (let i = 1; i < 420; i++) {
    const x = (rand(i) * w + t * (1 + (i % 3))) % w,
      y = rand(i + 652) * h + Math.sin(t * 0.28 + i) * 6
    c.globalAlpha = 0.46 + 0.34 * Math.sin(i + t * 0.94)
    c.fillStyle = white
    c.fillRect(x, y, i % 7 ? 1 : 2, i % 7 ? 1 : 2)
    if (i % 53 === 0) glow(c, x, y, 11, '#acb7ffae')
  }
  const k = (t % 8) / 1.6
  if (k < 1) {
    c.globalAlpha = Math.sin(k * Math.PI)
    const x = w * (0.84 - 0.42 * k),
      y = h * 0.45 * k
    line(
      c,
      [
        [x, y],
        [x + 110, y - 51],
      ],
      '#fffdea80',
      1.2,
    )
    glow(c, x, y, 6, white)
  }
  c.globalAlpha = 1
}
