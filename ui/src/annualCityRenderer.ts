import { themes, type AnnualReport2026, type Day } from './annualReportThemes'

type Point = [number, number]
const tau = Math.PI * 2
const gold = '#ffe69c'
const noise = (i: number) => (((Math.sin(i * 78.233) * 43758.5453) % 1) + 1) % 1

// Share world geometry and perspective with the offline poster.
export function cityScene(report: AnnualReport2026) {
  const [, night, horizon, light, accent] = themes[report.city.themeKey] || themes.other
  const metric = (d: Day) => (report.heightMetric === 'requests' ? d.requests : d.totalTokens)
  const days = report.daily.filter((d) => d.requests || d.totalTokens).sort((a, b) => metric(b) - metric(a))
  const peak = days.findIndex((d) => d.date === report.milestones.peakDay?.date)
  if (peak > 0) days.unshift(...days.splice(peak, 1))
  const max = Math.max(1, ...days.map(metric))
  const spacing = 1 / Math.sqrt(Math.max(days.length, 14))
  const towers = days.map((day, i) => ({
    day,
    angle: i * 2.399963,
    r: spacing * Math.sqrt(i) * 1.03,
    half: Math.min(0.082, spacing * (i ? 0.38 + 0.1 * noise(i) : 0.66)),
    height: i ? 0.055 + 0.67 * Math.sqrt(metric(day) / max) : 0.96,
    color: i % 5 === 0 ? accent : light,
    i,
  }))
  let hits: { path: Path2D; day: Day }[] = []
  function draw(
    c: CanvasRenderingContext2D,
    w: number,
    h: number,
    time: number,
    rotation: number,
    zoom: number,
    selected?: Day,
    hover?: Day,
  ) {
    hits = []
    const scale = Math.min(w * 0.409, h * 0.515) * zoom,
      cx = w / 2,
      cy = h * 0.603
    const project = (x: number, y: number, z: number): Point => {
      const k = (scale * 4) / (4 - z * 0.945 - y * 0.327)
      return [cx + x * k, cy + (z * 0.327 - y * 0.945) * k]
    }
    function glow(x: number, y: number, r: number, color: string) {
      const g = c.createRadialGradient(x, y, 0, x, y, r)
      g.addColorStop(0, color)
      g.addColorStop(1, color.slice(0, 7) + '00')
      c.fillStyle = g
      c.fillRect(x - r, y - r, 2 * r, 2 * r)
    }
    function stroke(points: Point[], color: string, width = 1) {
      c.beginPath()
      for (const p of points) c.lineTo(...p)
      c.strokeStyle = color
      c.lineWidth = width
      c.stroke()
    }
    const sky = c.createLinearGradient(0, 0, 0, h)
    sky.addColorStop(0, night)
    sky.addColorStop(0.52, horizon)
    sky.addColorStop(1, night)
    c.fillStyle = sky
    c.fillRect(0, 0, w, h)
    glow(cx, cy - h * 0.15, w * 0.51, light + '42')
    glow(cx + w * 0.19, cy - h * 0.19, w * 0.33, accent + '42')
    for (let i = 1; i < 750; i++) {
      const x = noise(i) * w,
        y = noise(i + 992) * h * 0.85,
        s = noise(i + 441) ** 6 * 1.8 + 0.38
      c.globalAlpha = 0.52 + 0.39 * Math.sin(i + time * 0.0017)
      c.fillStyle = i % 4 ? '#ffffff' : gold
      c.fillRect(x, y, s, s)
      if (i % 43 === 0) {
        glow(x, y, 13, accent + '80')
        c.fillRect(x - 4, y, 9, 0.7)
        c.fillRect(x, y - 5, 0.7, 11)
      }
    }
    c.globalAlpha = 1
    for (const sign of [-1, 1]) {
      c.beginPath()
      c.ellipse(cx, cy - scale * 0.39, scale * 1.14, scale * 0.26, sign * 0.21, 0, tau)
      c.strokeStyle = (sign > 0 ? accent : light) + '75'
      c.lineWidth = 1
      c.stroke()
      const a = time * 0.00017 * sign + sign * 2,
        x = scale * 1.14 * Math.cos(a),
        y = scale * 0.26 * Math.sin(a)
      glow(cx + x * 0.978 - sign * y * 0.208, cy - scale * 0.39 + y * 0.978 + sign * x * 0.208, 11, '#ffffff')
    }
    for (let i = -25; i <= 25; i++) {
      stroke([project(i / 9, 0, -2), project(i / 9, 0, 2.4)], light + '29')
      if (Math.abs(i) < 19) stroke([project(-3, 0, i / 9), project(3, 0, i / 9)], light + '29')
    }
    for (const r of [1.03, 1.09, 1.105, 1.23])
      stroke(
        Array.from({ length: 121 }, (_, j) =>
          project(r * Math.cos((tau * j) / 120), 0, r * Math.sin((tau * j) / 120)),
        ),
        light + '80',
        r === 1.09 ? 2 : 0.7,
      )
    const sorted = towers
      .map((t) => ({ ...t, x: t.r * Math.sin(t.angle + rotation), z: t.r * Math.cos(t.angle + rotation) }))
      .sort((a, b) => a.z - b.z)
    for (const { x, z, half, height, color } of sorted) {
      const [u, v] = project(x, 0, z),
        len = scale * height * 0.55
      const g = c.createLinearGradient(u, v, u, v + len)
      g.addColorStop(0, color + '58')
      g.addColorStop(1, color + '00')
      c.fillStyle = g
      c.fillRect(u - half * scale, v, half * scale * 2, len)
    }
    for (const { day, x, z, half, height, color, i } of sorted) {
      const active = day === selected || day === hover
      const tint = active ? gold : color
      const corner = (j: number, y: number): Point =>
        project(
          x + half * Math.sin(rotation + (j * Math.PI) / 2),
          y,
          z + half * Math.cos(rotation + (j * Math.PI) / 2),
        )
      const top = [0, 1, 2, 3].map((j) => corner(j, height)),
        base = [0, 1, 2, 3].map((j) => corner(j, 0))
      const [u, v] = project(x, height, z),
        width = half * scale
      if (day === selected) {
        const [bx, by] = project(x, 0, z)
        const beam = c.createLinearGradient(bx, by, u, 0)
        beam.addColorStop(0, gold + 'bc')
        beam.addColorStop(1, gold + '00')
        c.fillStyle = beam
        c.fillRect(bx - width, 0, width * 2, by)
        glow(bx, by, width * 3, gold + 'bc')
      }
      if (active || !i) glow(u, v, width * (4 + Math.sin(time * 0.005)), tint + 'aa')
      function face(points: Point[], fill: string | CanvasGradient) {
        const path = new Path2D()
        for (const p of points) path.lineTo(...p)
        path.closePath()
        c.fillStyle = fill
        c.fill(path)
        c.strokeStyle = active ? gold : tint + 'ac'
        c.lineWidth = active ? 2 : 0.65
        c.stroke(path)
        hits.push({ day, path })
      }
      for (let j = 0; j < 4; j++) {
        const k = (j + 1) % 4,
          a = top[j],
          b = top[k],
          d = base[j],
          e = base[k]
        if (a[0] >= b[0]) continue
        const g = c.createLinearGradient(0, v, 0, d[1])
        g.addColorStop(0, tint)
        g.addColorStop(0.09, j % 2 ? horizon : night)
        g.addColorStop(0.83, night)
        g.addColorStop(1, horizon)
        face([a, b, e, d], g)
        const rows = Math.min(50, Math.floor((d[1] - a[1]) / 5))
        for (let l = 1; l < rows; l++) {
          const t = l / rows,
            left = a[0] + (d[0] - a[0]) * t,
            right = b[0] + (e[0] - b[0]) * t
          c.fillStyle = (l + i) % 7 === 0 ? gold + 'b0' : tint + (j % 2 ? '84' : '45')
          c.fillRect(
            left + 1,
            a[1] + (d[1] - a[1]) * t,
            Math.max(0, (right - left - 2) * (0.3 + 0.65 * noise(l + i))),
            1.45,
          )
        }
      }
      face(top, active ? '#fffdeb' : tint + 'cf')
      glow(u, v, width * 1.65, tint + '66')
      if (!i || i % 9 === 2) {
        const tip = v - width * 1.95
        stroke(
          [
            [u - width * 0.52, v],
            [u, tip],
            [u + width * 0.52, v],
          ],
          gold,
          1.4,
        )
        stroke(
          [
            [u, tip - width],
            [u, v],
          ],
          '#fffde8',
          2,
        )
        glow(u, tip, width, gold + 'bc')
        if (!i) {
          glow(u, tip, scale * 0.16, gold + '8c')
          stroke(
            [
              [u, 0],
              [u, tip],
            ],
            gold + '35',
            7,
          )
          stroke(
            [
              [u, 0],
              [u, tip],
            ],
            gold + 'ca',
          )
        }
      }
    }
  }
  return {
    draw,
    towers,
    hit(c: CanvasRenderingContext2D, x: number, y: number) {
      for (let i = hits.length - 1; i >= 0; i--) if (c.isPointInPath(hits[i].path, x, y)) return hits[i].day
    },
  }
}

export function mountCity(canvas: HTMLCanvasElement, report: AnnualReport2026, select: (day?: Day) => void) {
  const scene = cityScene(report),
    c = canvas.getContext('2d')!,
    events = new AbortController()
  const motion = matchMedia('(prefers-reduced-motion: reduce)')
  let cruise = !motion.matches
  let angle = 0.6,
    velocity = 0,
    target: number | undefined,
    zoom = 1,
    desired = 1,
    raf = 0,
    last = 0
  let drag: number | undefined,
    start = 0,
    travel = 0,
    selected: Day | undefined,
    hover: Day | undefined
  function tick(time: number) {
    const w = canvas.clientWidth,
      h = canvas.clientHeight,
      dpr = window.devicePixelRatio || 1
    if (canvas.width !== Math.round(w * dpr) || canvas.height !== Math.round(h * dpr)) {
      canvas.width = Math.round(w * dpr)
      canvas.height = Math.round(h * dpr)
      c.setTransform(dpr, 0, 0, dpr, 0, 0)
    }
    const dt = Math.min(3, (time - last) / 16.67)
    last = time
    if (motion.matches) {
      velocity = 0
      angle = target ?? angle
      zoom = desired
    } else if (target !== undefined) angle += (target - angle) * 0.085 * dt
    else if (drag === undefined) {
      angle += (velocity + (!cruise || hover || selected ? 0 : 0.0011)) * dt
      velocity *= 0.92 ** dt
    }
    zoom += (desired - zoom) * 0.1 * dt
    if (w && h) scene.draw(c, w, h, motion.matches ? 0 : time, angle, zoom, selected, hover)
    if (w && h && !motion.matches) raf = requestAnimationFrame(tick)
  }
  function invalidate() {
    cancelAnimationFrame(raf)
    raf = requestAnimationFrame(tick)
  }
  const sizeObserver = new ResizeObserver(invalidate)
  sizeObserver.observe(canvas)
  const options = { signal: events.signal }
  motion.addEventListener('change', invalidate, options)
  const hit = (e: PointerEvent) =>
    scene.hit(
      c,
      (e.offsetX * canvas.width) / canvas.clientWidth,
      (e.offsetY * canvas.height) / canvas.clientHeight,
    )
  function focusDate(date: string) {
    const t = scene.towers.find((t) => t.day.date === date)
    if (!t) return
    target = -t.angle + tau * Math.round((angle + t.angle) / tau)
    desired = t.i ? 1.23 : 1.08
    choose(t.day)
  }
  function choose(day?: Day) {
    invalidate()
    selected = day
    select(day)
  }
  function adjust(factor: number) {
    invalidate()
    desired = Math.max(0.55, Math.min(2.4, desired * factor))
  }
  canvas.addEventListener(
    'pointerdown',
    (e) => {
      canvas.setPointerCapture(e.pointerId)
      drag = e.pointerId
      travel = velocity = 0
      start = e.clientX
      target = undefined
    },
    options,
  )
  canvas.addEventListener(
    'pointermove',
    (e) => {
      if (motion.matches) invalidate()
      if (drag === undefined) {
        hover = hit(e)
        canvas.style.cursor = hover ? 'pointer' : 'grab'
      } else if (drag === e.pointerId) {
        const dx = e.clientX - start
        start = e.clientX
        travel += Math.abs(dx)
        velocity = dx * 0.008
        angle += velocity
      }
    },
    options,
  )
  canvas.addEventListener(
    'pointerup',
    (e) => {
      if (e.pointerId === drag) {
        drag = undefined
        if (travel < 5) {
          const day = hit(e)
          if (day) focusDate(day.date)
          else {
            target = undefined
            choose()
          }
        }
      }
    },
    options,
  )
  canvas.addEventListener(
    'pointercancel',
    () => {
      drag = undefined
    },
    options,
  )
  canvas.addEventListener(
    'pointerleave',
    () => {
      if (motion.matches) invalidate()
      hover = undefined
    },
    options,
  )
  canvas.addEventListener(
    'wheel',
    (e) => {
      e.preventDefault()
      adjust(e.deltaY < 0 ? 1.13 : 1 / 1.13)
    },
    { ...options, passive: false },
  )
  raf = requestAnimationFrame(tick)
  return {
    adjust,
    reset() {
      target = undefined
      desired = 1
      velocity = 0
      choose()
    },
    focusDate,
    setCruise(enabled: boolean) {
      cruise = enabled
      velocity = 0
      if (enabled) {
        target = undefined
        choose()
      }
    },
    destroy() {
      cancelAnimationFrame(raf)
      sizeObserver.disconnect()
      events.abort()
    },
  }
}
