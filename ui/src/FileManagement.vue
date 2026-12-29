<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { adminApi, type AnnualReportConfig, type ManagedFile } from './api'
const asFile = (row: unknown) => row as ManagedFile
const files = ref<ManagedFile[]>([]), report = ref<AnnualReportConfig>({ enabled: false, videoUrl: '', posterUrl: '', title: '', subtitle: '' })
const progress = ref(0), uploading = ref(false), overwrite = ref(false), input = ref<HTMLInputElement>()
const refresh = async () => { files.value = (await adminApi.files()).data.files; report.value = (await adminApi.annualReport()).data }
onMounted(refresh)
function choose() { input.value?.click() }
async function upload(event: Event) { const file = (event.target as HTMLInputElement).files?.[0]; if (!file) return; uploading.value = true; progress.value = 0; try { await adminApi.uploadFile(file, overwrite.value, p => progress.value = p); ElMessage.success('文件上传成功'); await refresh() } catch (e: any) { ElMessage.error(e?.response?.data?.message ?? e?.response?.data?.error?.message ?? '上传失败') } finally { uploading.value = false; (event.target as HTMLInputElement).value = '' } }
async function bind(file: ManagedFile, poster = false) { report.value = { ...report.value, enabled: true, ...(poster ? { posterUrl: file.url } : { videoUrl: file.url }) }; await adminApi.updateAnnualReport(report.value); ElMessage.success(poster ? '已设为报告封面' : '已设为年度报告视频'); await refresh() }
async function remove(file: ManagedFile) { await ElMessageBox.confirm(`确认删除 ${file.filename}？`, '删除文件', { type: 'warning' }); await adminApi.deleteFile(file.filename); ElMessage.success('文件已删除'); await refresh() }
async function toggle() { report.value = (await adminApi.updateAnnualReport({ ...report.value, enabled: !report.value.enabled })).data; ElMessage.success(report.value.enabled ? '年度报告已开启' : '年度报告已停用') }
async function copy(url: string) { await navigator.clipboard.writeText(url); ElMessage.success('地址已复制') }
</script>
<template>
  <section class="page-panel file-management"><div class="panel-head"><div><p class="eyebrow">STATIC MEDIA LIBRARY</p><h2>文件管理</h2></div><el-button @click="refresh">刷新</el-button></div>
    <el-alert :title="`年度报告：${report.enabled ? '已开启' : '已停用'} · 视频 ${report.videoUrl || '未设置'} · 封面 ${report.posterUrl || '未设置'}`" type="info" :closable="false" show-icon><template #default><el-button size="small" @click="toggle">{{ report.enabled ? '停用' : '开启' }}</el-button></template></el-alert>
    <div class="file-upload"><input ref="input" type="file" hidden accept=".mp4,.webm,.mov,.m4v,.jpg,.jpeg,.png,.webp,.gif,.pdf" @change="upload"><el-button type="primary" :loading="uploading" @click="choose">选择或拖拽上传</el-button><el-checkbox v-model="overwrite">覆盖同名文件</el-checkbox><span>支持视频、图片、PDF，单文件上限 500MB</span><el-progress v-if="uploading" :percentage="progress" /></div>
    <el-table :data="files" class="dense-table"><el-table-column prop="filename" label="文件名" min-width="220"/><el-table-column prop="contentType" label="类型" width="140"/><el-table-column label="大小" width="100"><template #default="{row}">{{ (row.size / 1024 / 1024).toFixed(1) }} MB</template></el-table-column><el-table-column prop="updatedAt" label="更新时间" width="190"/><el-table-column label="操作" min-width="300"><template #default="{row}"><el-button link @click="copy(row.url)">复制地址</el-button><el-button v-if="row.contentType?.startsWith('video/')" link type="primary" @click="bind(asFile(row))">设为年度报告视频</el-button><el-button v-if="row.contentType?.startsWith('image/')" link type="primary" @click="bind(asFile(row), true)">设为报告封面</el-button><el-button link type="danger" @click="remove(asFile(row))">删除</el-button></template></el-table-column></el-table>
  </section>
</template>
