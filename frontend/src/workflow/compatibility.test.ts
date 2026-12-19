// @vitest-environment jsdom
import { expect, it } from 'vitest'
import { Node } from '@antv/x6'
import { register } from '@antv/x6-vue-shape'
import { defineComponent, h } from 'vue'

it('registers a Vue node in X6', () => {
  register({
    shape: 'flowmind-test',
    width: 120,
    height: 48,
    component: defineComponent(() => () => h('span', '开始')),
  })
  expect(Node.create({ shape: 'flowmind-test' }).getSize()).toEqual({ width: 120, height: 48 })
})

