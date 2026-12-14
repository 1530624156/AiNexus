<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { adminApi, type LoginSettings } from './api'

const settings = ref<LoginSettings>()
const loading = ref(false)
const saving = ref(false)
const callback = computed(() => (settings.value?.publicBaseUrl?.trim().replace(/\/+$/, '') || window.location.origin)
  + '/api/auth/cas/callback?state=…')

async function load() {
  loading.value = true
  try { settings.value = (await adminApi.loginSettings()).data }
  catch { ElMessage.error('登录方式加载失败') }
  finally { loading.value = false }
}

async function save() {
  if (!settings.value || saving.value) return
  const { passwordEnabled, githubEnabled, casEnabled, casServerUrl, publicBaseUrl } = settings.value
  if (!passwordEnabled && !githubEnabled && !casEnabled) return ElMessage.warning('请至少启用一种登录方式')
  if (casEnabled && (!casServerUrl.trim() || !publicBaseUrl.trim())) return ElMessage.warning('请填写 CAS 服务地址和 AiNexus 根地址')
  saving.value = true
  try {
    settings.value = (await adminApi.updateLoginSettings({ passwordEnabled, githubEnabled, casEnabled, casServerUrl, publicBaseUrl })).data
    ElMessage.success('登录方式已保存并即时生效')
  } catch (error: any) {
    ElMessage.error(error?.response?.data?.error?.message ?? '保存登录方式失败')
  } finally { saving.value = false }
}

onMounted(load)
</script>

<template>
  <section class="settings-section login-settings" v-loading="loading">
    <h3>登录方式</h3>
    <el-form v-if="settings" label-position="top" :disabled="saving" @submit.prevent="save">
      <el-alert v-if="settings.legacyBoundGithubOnly" type="warning" :closable="false" show-icon
                title="当前仍沿用旧规则，已绑定 GitHub 的用户只能通过 GitHub 登录。保存后，以下开关将对所有普通用户生效。" />
      <div class="method">
        <div><b>账号密码</b><small>关闭后，管理员仍可从登录页的「管理员登录」入口进入后台。</small></div>
        <el-switch v-model="settings.passwordEnabled" aria-label="账号密码" />
      </div>
      <div class="method">
        <div><b>GitHub</b><small>仅限已绑定的账号。请在下方「GitHub Star 准入」中保存 OAuth 配置，无需启用 Star 准入。</small></div>
        <el-switch v-model="settings.githubEnabled" aria-label="GitHub" />
      </div>
      <div class="method">
        <div><b>统一认证 · CAS 2.0</b><small>仅允许与 CAS 用户名完全一致的已启用普通账号登录，不自动创建账号。</small></div>
        <el-switch v-model="settings.casEnabled" aria-label="统一认证" />
      </div>
      <template v-if="settings.casEnabled">
        <el-form-item label="CAS 服务地址" required>
          <el-input v-model.trim="settings.casServerUrl" placeholder="https://sso.example.com/cas" maxlength="512" />
          <small>填写 HTTPS 服务根地址，系统会自动追加 /login 和 /serviceValidate。</small>
        </el-form-item>
        <el-form-item label="AiNexus 根地址" required>
          <el-input v-model.trim="settings.publicBaseUrl" placeholder="https://ai.example.com" maxlength="512" />
          <small>填写用户访问登录页的 HTTPS 根地址。请在 CAS 中允许以下回调地址，state 参数每次登录都会变化。</small>
          <code>{{ callback }}</code>
        </el-form-item>
      </template>
      <el-button type="primary" native-type="submit" :loading="saving">保存登录方式</el-button>
    </el-form>
    <el-button v-else-if="!loading" @click="load">重新加载登录方式</el-button>
  </section>
</template>

<style scoped>
.method { display: flex; justify-content: space-between; align-items: center; gap: 24px; margin-bottom: 18px; }
.method b { color: #263449; font-size: 14px; }
.login-settings small, .login-settings code { display: block; margin-top: 4px; font-size: 12px; line-height: 1.6; overflow-wrap: anywhere; }
.login-settings .el-alert { margin-bottom: 18px; }
.login-settings code { color: #5844aa; }
</style>
