<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref } from 'vue'
import { publicApi, type AnnualReportConfig } from './api'

const fallbackUrl = String(import.meta.env.VITE_ANNUAL_REPORT_VIDEO_URL ?? '')
const config = ref<AnnualReportConfig>({ enabled: false, videoUrl: '', title: '', subtitle: '', posterUrl: '' })
const configLoaded = ref(false)
const previewVideo = ref<HTMLVideoElement | null>(null)
const modalVideo = ref<HTMLVideoElement | null>(null)
const isOpen = ref(false)
const previewFailed = ref(false)
const modalFailed = ref(false)
const modalLoading = ref(true)
const duration = ref(0)
const videoKey = ref(0)
let previousBodyOverflow = ''
function validUrl(value: string) { const url = value.trim(); return /^(https?:\/\/|\/)/i.test(url) ? url : '' }
const videoUrl = computed(() => {
  if (!configLoaded.value) return validUrl(fallbackUrl)
  if (!config.value.enabled) return ''
  return validUrl(config.value.videoUrl) || validUrl(fallbackUrl)
})
const posterUrl = computed(() => validUrl(config.value.posterUrl))
const visible = computed(() => Boolean(videoUrl.value))
const durationLabel = computed(() => { if (!Number.isFinite(duration.value) || duration.value <= 0) return '--:--'; const seconds = Math.round(duration.value); return `${Math.floor(seconds / 60)}:${String(seconds % 60).padStart(2, '0')}` })
function captureMetadata(event: Event) { const video = event.target as HTMLVideoElement; if (Number.isFinite(video.duration) && video.duration > 0) duration.value = video.duration }
function seekPreviewFrame() { const video = previewVideo.value; if (!video || !video.seekable.length) return; try { video.currentTime = Math.min(0.5, video.seekable.end(0)) } catch { /* metadata may not be seekable yet */ } }
function openPlayer() { isOpen.value = true; modalFailed.value = false; modalLoading.value = true; previousBodyOverflow = document.body.style.overflow; document.body.style.overflow = 'hidden'; void nextTick(async () => { try { await modalVideo.value?.play() } catch { /* native controls remain available */ } }) }
function closePlayer() { modalVideo.value?.pause(); isOpen.value = false; document.body.style.overflow = previousBodyOverflow }
function retryLoad() { modalFailed.value = false; modalLoading.value = true; videoKey.value += 1; void nextTick(() => modalVideo.value?.load()) }
function onModalLoaded(event: Event) { modalLoading.value = false; captureMetadata(event) }
function onModalError() { modalLoading.value = false; modalFailed.value = true }
function onEscape(event: KeyboardEvent) { if (event.key === 'Escape' && isOpen.value) closePlayer() }
onMounted(() => { window.addEventListener('keydown', onEscape); void publicApi.annualReport().then(({ data }) => { config.value = data; configLoaded.value = true }).catch(() => { configLoaded.value = true; config.value.enabled = Boolean(validUrl(fallbackUrl)) }) })
onBeforeUnmount(() => { window.removeEventListener('keydown', onEscape); if (isOpen.value) closePlayer() })
</script>

<template>
  <section v-if="visible" class="annual-video-card" aria-labelledby="annual-video-title">
    <div class="annual-video-copy"><span class="annual-video-pill">2026 年度全站报告</span><h2 id="annual-video-title">{{ config.title || 'AiNexus 2026 年度全站报告' }}</h2><p>{{ config.subtitle || '回顾 2026 这一年，全景呈现 AiNexus 全站高光数据、产品演进与社区成长。' }}</p><div class="annual-video-actions"><button type="button" class="annual-video-watch" @click="openPlayer">▶ 立即观看年度报告</button><small>{{ durationLabel }} · 全员可观看</small></div></div>
    <button type="button" class="annual-video-stage" aria-label="播放 AiNexus 2026 年度全站报告" @click="openPlayer"><video ref="previewVideo" class="annual-video-preview" :src="`${videoUrl}#t=0.5`" :poster="posterUrl || undefined" preload="metadata" muted playsinline aria-hidden="true" @loadedmetadata="captureMetadata" @loadeddata="seekPreviewFrame" @error="previewFailed = true" /><span v-if="previewFailed" class="annual-video-preview-fallback">年度报告视频</span><span class="annual-video-big-play" aria-hidden="true">▶</span><span class="annual-video-duration">{{ durationLabel }}</span></button>
    <Teleport to="body"><div v-if="isOpen" class="annual-video-modal" role="dialog" aria-modal="true" aria-labelledby="annual-video-modal-title" @click.self="closePlayer"><div class="annual-video-modal-panel"><header class="annual-video-modal-head"><h2 id="annual-video-modal-title">{{ config.title || 'AiNexus 2026 年度全站报告' }}</h2><button type="button" class="annual-video-close" aria-label="关闭播放器" @click="closePlayer">×</button></header><div class="annual-video-player-wrap"><video :key="videoKey" ref="modalVideo" class="annual-video-player" :src="videoUrl" :poster="posterUrl || undefined" controls playsinline preload="metadata" @loadedmetadata="onModalLoaded" @canplay="modalLoading = false" @error="onModalError" /><div v-if="modalLoading && !modalFailed" class="annual-video-status" role="status">正在加载年度报告…</div><div v-if="modalFailed" class="annual-video-status annual-video-error" role="alert"><p>视频加载失败，请检查网络后重试。</p><button type="button" @click="retryLoad">重试加载</button></div></div></div></div></Teleport>
  </section>
</template>

<style scoped>
.annual-video-card{display:grid;grid-template-columns:minmax(240px,.85fr) minmax(320px,1.15fr);gap:clamp(22px,4vw,52px);align-items:center;margin:0 0 24px;padding:clamp(22px,3vw,34px);border:1px solid color-mix(in srgb,var(--ink) 15%,var(--line));border-radius:16px;background:linear-gradient(135deg,color-mix(in srgb,var(--ink) 96%,#fff),var(--ink-2));color:#f5f8f3}.annual-video-copy{min-width:0}.annual-video-pill{display:inline-flex;padding:6px 11px;border:1px solid rgba(236,110,71,.55);border-radius:999px;color:#ffd0bd;font:10px 'DM Mono',monospace}.annual-video-copy h2{margin:15px 0 10px;color:#fff;font:700 clamp(23px,3vw,34px)/1.2 'Playfair Display',serif}.annual-video-copy p{max-width:410px;margin:0;color:#c6d8cf;font-size:13px;line-height:1.7}.annual-video-actions{display:flex;align-items:center;gap:14px;margin-top:23px}.annual-video-watch{padding:11px 16px;border:1px solid var(--accent);border-radius:8px;background:var(--accent);color:#fff;cursor:pointer;font-weight:700}.annual-video-actions small{color:#a9c0b3;font:10px 'DM Mono',monospace}.annual-video-stage{position:relative;min-width:0;aspect-ratio:16/9;overflow:hidden;padding:0;border:1px solid rgba(236,110,71,.6);border-radius:13px;background:#102b24;cursor:pointer}.annual-video-preview,.annual-video-player{display:block;width:100%;height:100%;object-fit:cover;background:#102b24}.annual-video-stage:after{content:'';position:absolute;inset:0;background:rgba(15,45,36,.35);pointer-events:none}.annual-video-big-play{position:absolute;z-index:1;top:50%;left:50%;transform:translate(-50%,-50%);font-size:34px;color:#fff}.annual-video-duration{position:absolute;z-index:2;right:11px;bottom:10px;padding:4px 7px;border-radius:4px;background:rgba(9,25,20,.72);color:#fff;font:10px 'DM Mono',monospace}.annual-video-preview-fallback{position:absolute;inset:0;display:grid;place-items:center;color:#b9cec2}.annual-video-modal{position:fixed;z-index:3000;inset:0;display:grid;place-items:center;padding:22px;background:rgba(5,18,14,.82)}.annual-video-modal-panel{width:min(1100px,100%);overflow:hidden;border:1px solid rgba(236,110,71,.55);border-radius:14px;background:#102b24}.annual-video-modal-head{display:flex;align-items:center;justify-content:space-between;padding:13px 17px;color:#fff}.annual-video-modal-head h2{margin:0;font-size:15px}.annual-video-close{width:32px;height:32px;border:1px solid rgba(255,255,255,.28);border-radius:50%;background:transparent;color:#fff;cursor:pointer;font-size:23px}.annual-video-player-wrap{position:relative;aspect-ratio:16/9;background:#071812}.annual-video-status{position:absolute;inset:0;display:grid;place-items:center;color:#d3e1da;font-size:14px}.annual-video-error{align-content:center;gap:13px;text-align:center}@media(max-width:700px){.annual-video-card{grid-template-columns:1fr;gap:20px}.annual-video-stage{order:-1}}
</style>
