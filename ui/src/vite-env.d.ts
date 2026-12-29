/// <reference types="vite/client" />

interface ImportMetaEnv {
  readonly VITE_ANNUAL_REPORT_VIDEO_URL?: string
  readonly VITE_LOCAL_ANNUAL_VIDEO_FILE?: string
}

interface ImportMeta {
  readonly env: ImportMetaEnv
}
