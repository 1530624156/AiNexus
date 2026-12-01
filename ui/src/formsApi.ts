import { api } from './api'

export const fieldTypes = {
  TEXT: '单行文本', TEXTAREA: '多行文本', NUMBER: '数字', DATE: '日期',
  RADIO: '单选', CHECKBOX: '多选', SELECT: '下拉选择', HEADING: '标题', NOTE: '说明', DIVIDER: '分隔线',
} as const
export type FieldType = keyof typeof fieldTypes
export const isLayout = (type: FieldType) => type === 'HEADING' || type === 'NOTE' || type === 'DIVIDER'
export type FormField = { id: string; type: FieldType; label: string; required: boolean; options: string[]; min?: number | null; max?: number | null }
export type FormInput = { title: string; description: string; onePerUser: boolean; fields: FormField[] }
export type FormSummary = { id: number; title: string; description: string; status: 'DRAFT' | 'PUBLISHED' | 'CLOSED'; publishedVersion: number | null }
export type AdminForm = FormSummary & FormInput
export type PublishedForm = AdminForm & { alreadySubmitted: boolean }
export type Answers = Record<string, string | number | string[]>
export type SubmissionSummary = { id: number; username: string; version: number; submittedAt: string }
export type SubmissionDetail = SubmissionSummary & { fields: FormField[]; answers: Answers }
export type DateFilter = { from?: string; to?: string }

const admin = '/admin/forms'
const portal = '/console/forms'
export const formsApi = {
  adminList: () => api.get<FormSummary[]>(admin),
  adminDetail: (id: number) => api.get<AdminForm>(`${admin}/${id}`),
  create: (body: FormInput) => api.post<AdminForm>(admin, body),
  update: (id: number, body: FormInput) => api.put<AdminForm>(`${admin}/${id}`, body),
  publish: (id: number) => api.post<AdminForm>(`${admin}/${id}/publish`),
  close: (id: number) => api.post<AdminForm>(`${admin}/${id}/close`),
  submissions: (id: number, params: DateFilter & { page: number; size: number }) =>
    api.get<{ items: SubmissionSummary[]; total: number }>(`${admin}/${id}/submissions`, { params }),
  submission: (id: number, submissionId: number) => api.get<SubmissionDetail>(`${admin}/${id}/submissions/${submissionId}`),
  export: (id: number, params: DateFilter) => api.get<Blob>(`${admin}/${id}/submissions/export`, { params, responseType: 'blob' }),
  list: () => api.get<FormSummary[]>(portal),
  detail: (id: number) => api.get<PublishedForm>(`${portal}/${id}`),
  submit: (id: number, version: number, answers: Answers) => api.post(`${portal}/${id}/submissions`, { version, answers }),
}
