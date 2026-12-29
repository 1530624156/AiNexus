export function ambientAudio() {
  let ctx: AudioContext | undefined,
    timer: number | undefined,
    beat = 0
  const scale = [0, 2, 4, 7, 9]
  function tone(index: number, octave: number, length: number, volume: number) {
    if (!ctx || ctx.state === 'suspended') return
    const osc = ctx.createOscillator(),
      gain = ctx.createGain(),
      now = ctx.currentTime
    osc.type = octave === 1 ? 'triangle' : 'sine'
    osc.frequency.value = 110 * octave * 2 ** (scale[index % 5] / 12)
    gain.gain.setValueAtTime(0, now)
    gain.gain.linearRampToValueAtTime(volume, now + length * 0.18)
    gain.gain.exponentialRampToValueAtTime(0.0001, now + length)
    osc.connect(gain).connect(ctx.destination)
    osc.start()
    osc.stop(now + length)
  }
  function pad() {
    tone(beat, 1, 6, 0.052)
    tone(beat + 3, 2, 5, 0.035)
    beat += Math.random() < 0.5 ? 2 : 3
  }
  return {
    play() {
      if (!window.AudioContext) return false
      ctx ??= new AudioContext()
      void ctx.resume()
      pad()
      timer ??= window.setInterval(pad, 2900)
      return true
    },
    mute() {
      clearInterval(timer)
      timer = undefined
      void ctx?.suspend()
    },
    wind() {
      if (!ctx || ctx.state !== 'running') return
      const now = ctx.currentTime,
        osc = ctx.createOscillator(),
        gain = ctx.createGain()
      osc.frequency.setValueAtTime(196, now)
      osc.frequency.exponentialRampToValueAtTime(784, now + 0.65)
      gain.gain.setValueAtTime(0, now)
      gain.gain.linearRampToValueAtTime(0.018, now + 0.18)
      gain.gain.exponentialRampToValueAtTime(0.0001, now + 0.72)
      osc.connect(gain).connect(ctx.destination)
      osc.start()
      osc.stop(now + 0.75)
    },
    chord() {
      scale.forEach((_, i) => tone(i, 4, 1.9, 0.018))
    },
    bell() {
      tone(beat, 8, 1, 0.05)
      tone(beat + 2, 16, 0.6, 0.02)
    },
    close() {
      clearInterval(timer)
      void ctx?.close()
    },
  }
}
