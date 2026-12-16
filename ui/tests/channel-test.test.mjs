import { test } from 'node:test'
import assert from 'node:assert/strict'
import { readFile } from 'node:fs/promises'
import { parse } from 'vue/compiler-sfc'

test('channel test offers an opt-in stream mode and labels completed results', async () => {
  const source = await readFile(new URL('../src/App.vue', import.meta.url), 'utf8')
  const { descriptor, errors } = parse(source)
  assert.deepEqual(errors, [])
  const script = descriptor.scriptSetup.content
  const template = descriptor.template.content
  assert.match(script, /const testStream = ref\(false\)/)
  assert.match(script, /function openChannelTest\([^]*?testStream\.value = false/)
  assert.match(script, /const stream = testStream\.value/)
  assert.match(script, /adminApi\.testChannel\([^]*?prompt: testPrompt\.value, stream/)
  assert.match(script, /resultStream\.value = stream/)
  assert.match(template, /v-model="testStream"/)
  assert.match(template, /结果将在测试完成后展示/)
  assert.match(template, /resultStream \? '流式' : '非流式'/)
})

test('channel test API accepts an optional boolean stream field', async () => {
  const source = await readFile(new URL('../src/api.ts', import.meta.url), 'utf8')
  assert.match(source, /testChannel: \(id: number, body: \{ modelNames\?: string\[\]; prompt\?: string; stream\?: boolean \}\)/)
})
