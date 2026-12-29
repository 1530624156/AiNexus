import { cityScene } from './annualCityRenderer'
import { curve, radar } from './annualStoryVisuals'
import { badgeIcon, duration, timeOf, format, percent, themes, type AnnualReport2026 } from './annualReportThemes'

export function annualPoster(r: AnnualReport2026, mode = 0) {
  const canvas = document.createElement('canvas')
  canvas.width = 1080
  canvas.height = 1920
  const c = canvas.getContext('2d')!,
    [, night, , light, accent] = themes[r.city.themeKey] || themes.other
  c.scale(2, 2)
  c.fillStyle = night
  c.fillRect(0, 0, 540, 960)
  if (mode === 0) {
    c.save()
    c.translate(0, 185)
    c.beginPath()
    c.rect(0, 0, 540, 370)
    c.clip()
    cityScene(r).draw(c, 540, 370, 400, 0.6, 1)
    c.restore()
  }
  function text(label: string, x: number, y: number, size: number, color = '#fff9ed', limit = 460) {
    c.font = `${size >= 20 ? 'bold' : ''} ${size}px sans-serif`
    c.fillStyle = color
    c.fillText(label, x, y, limit)
  }
  c.textAlign = 'center'
  text('✦    A I N E X U S    /    2 0 2 6    ✦', 270, 52, 13, accent)
  if (mode === 0) {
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
  } else if (mode === 1) {
    c.textAlign = 'left'
    text('年度数据  /  26', 40, 122, 36)
    text(r.city.cityName + ' · ' + r.city.personaTitle, 40, 162, 17, accent)
    text(
      r.heightMetric === 'requests'
        ? format(r.summary.totalRequests, ' 次请求')
        : format(r.summary.totalTokens, ' Token'),
      40,
      241,
      42,
      light,
    )
    c.save()
    c.translate(20, 174)
    c.scale(0.89, 0.89)
    curve(c, r, 3)
    c.restore()
    text('01 — 12　 /　月度轨迹', 40, 605, 14, accent)
    const nightCall = r.moments?.latestNightCall
    text(
      nightCall ? `${nightCall.date} · ${timeOf(nightCall.time || nightCall.dateTime)}` : '暂无深夜记录',
      40,
      670,
      26,
    )
    if (nightCall) text('夜深时，你还在与 ' + nightCall.model + ' 对话。', 40, 706, 17)
    text(
      '约 ' +
        format(r.conversions?.estimatedChars, ' 字') +
        '　 /　《三体》 ' +
        format(r.conversions?.threeBodyBooks, ' 册'),
      40,
      779,
      19,
      light,
    )
    text('累计思考　' + duration(r), 40, 825, 22)
  } else {
    text('勋章收藏', 270, 114, 38)
    c.save()
    c.translate(73, 128)
    c.scale(0.704, 0.704)
    radar(c, r, 3)
    c.restore()
    const earned = r.badges?.filter((b) => b?.unlocked).slice(0, 10) ?? []
    text(r.badges?.length ? `已解锁 ${earned.length} 枚` : '暂无勋章记录', 270, 556, 18, accent)
    earned.forEach((b, i) => {
      const x = 78 + (i % 5) * 96,
        y = 616 + 92 * Math.floor(i / 5)
      c.strokeStyle = '#ffe49b'
      c.beginPath()
      c.arc(x, y, 23, 0, Math.PI * 2)
      c.stroke()
      text(badgeIcon(b.icon), x, y + 9, 24, '#ffe49b')
      text(b.name, x, y + 49, 14, '#fff', 90)
    })
    c.strokeStyle = accent
    c.strokeRect(95, 793, 350, 60)
    text(r.city.personaTitle, 270, 833, 26, accent, 328)
    c.textAlign = 'left'
  }
  text('@' + r.account.username, 48, 909, 20, '#fff', 272)
  c.strokeStyle = accent
  c.strokeRect(345, 881, 146, 42)
  text('AiNexus  2026', 362, 908, 16, accent)
  return canvas.toDataURL('image/png')
}
