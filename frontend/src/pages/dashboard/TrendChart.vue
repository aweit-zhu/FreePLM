<script setup lang="ts">
import { computed, ref } from 'vue'
import type { DashboardStats } from '@/api/types'
import { monthLabel, ticks } from './dashboard'

/** 每月建立與結案件數。滑鼠移到月份上，或以鍵盤選取時顯示數值；也可以改用表格查看。 */
const props = defineProps<{ months: DashboardStats['months'] }>()
const HEIGHT = 220
const PAD = { top: 12, right: 8, bottom: 28, left: 36 }
const SERIES = [
  { key: 'created', label: '建立', color: 'var(--series-1)' },
  { key: 'closed', label: '結案', color: 'var(--series-2)' },
] as const

const width = ref(600)
const table = ref(false)
const active = ref<number | null>(null)

const scale = computed(() => ticks(Math.max(1, ...props.months.flatMap((m) => [m.created, m.closed]))))
const plotHeight = HEIGHT - PAD.top - PAD.bottom
const y = (value: number) => PAD.top + plotHeight * (1 - value / scale.value[scale.value.length - 1]!)
const band = computed(() => (width.value - PAD.left - PAD.right) / props.months.length)
const bar = computed(() => Math.min(20, Math.max(4, band.value * 0.3)))
/** 畫面較窄時隔月標示，避免文字重疊。 */
const every = computed(() => (band.value < 44 ? (band.value < 24 ? 3 : 2) : 1))

/** 兩根長條相距 2px；上方圓角，底部貼齊基準線。 */
function path(index: number, series: number, value: number): string {
  if (!value) return ''
  const w = bar.value
  const x = PAD.left + band.value * (index + 0.5) + (series === 0 ? -w - 1 : 1)
  const top = y(value)
  const r = Math.min(4, w / 2, y(0) - top)
  return `M${x} ${y(0)}V${top + r}q0 ${-r} ${r} ${-r}h${w - 2 * r}q${r} 0 ${r} ${r}V${y(0)}Z`
}

const tooltipLeft = computed(() => {
  const center = PAD.left + band.value * ((active.value ?? 0) + 0.5)
  return Math.min(Math.max(center, 64), width.value - 64)
})
</script>

<template>
  <div class="chart">
    <div class="row items-center q-gutter-x-md q-mb-sm">
      <span v-for="s in SERIES" :key="s.key" class="row items-center text-body2">
        <span class="swatch" :style="{ background: s.color }" />{{ s.label }}
      </span>
      <q-space />
      <q-btn flat dense no-caps color="primary" :label="table ? '以圖表顯示' : '以表格顯示'" @click="table = !table" />
    </div>
    <q-markup-table v-if="table" flat dense>
      <thead>
        <tr>
          <th class="text-left">月份</th>
          <th v-for="s in SERIES" :key="s.key" class="text-right">{{ s.label }}</th>
        </tr>
      </thead>
      <tbody>
        <tr v-for="m in months" :key="m.month">
          <td>{{ m.month }}</td>
          <td v-for="s in SERIES" :key="s.key" class="text-right">{{ m[s.key] }}</td>
        </tr>
      </tbody>
    </q-markup-table>
    <div v-else class="relative-position">
      <q-resize-observer @resize="width = Math.max(240, $event.width)" />
      <svg :width="width" :height="HEIGHT" role="group" aria-label="近 12 個月每月建立與結案件數">
        <g v-for="t in scale" :key="t">
          <line :x1="PAD.left" :x2="width - PAD.right" :y1="y(t)" :y2="y(t)" class="grid" />
          <text :x="PAD.left - 8" :y="y(t) + 4" text-anchor="end">{{ t }}</text>
        </g>
        <g v-for="(m, i) in months" :key="m.month">
          <rect v-if="active === i" :x="PAD.left + band * i" :y="PAD.top" :width="band" :height="plotHeight" class="hover" />
          <path v-for="(s, k) in SERIES" :key="s.key" :d="path(i, k, m[s.key])" :fill="s.color" />
          <text v-if="i % every === 0" :x="PAD.left + band * (i + 0.5)" :y="HEIGHT - 8" text-anchor="middle">{{ monthLabel(m.month, i === 0) }}</text>
          <rect
            :x="PAD.left + band * i"
            :y="PAD.top"
            :width="band"
            :height="plotHeight"
            fill="transparent"
            tabindex="0"
            role="img"
            :aria-label="`${m.month}，建立 ${m.created} 件，結案 ${m.closed} 件`"
            @pointerenter="active = i"
            @pointerleave="active = null"
            @focus="active = i"
            @blur="active = null"
          />
        </g>
      </svg>
      <div v-if="active !== null" class="tip" :style="{ left: `${tooltipLeft}px` }">
        <div class="text-caption text-grey-8">{{ months[active]!.month }}</div>
        <div v-for="s in SERIES" :key="s.key" class="row items-center no-wrap">
          <span class="key" :style="{ background: s.color }" /><strong class="q-mr-xs">{{ months[active]![s.key] }}</strong>{{ s.label }}
        </div>
      </div>
    </div>
  </div>
</template>

<style scoped>
.chart {
  --series-1: #1565c0;
  --series-2: #f47230;
}
.chart svg {
  display: block;
}
.chart text {
  font-size: 12px;
  fill: #616161;
}
.chart rect:focus {
  outline: 2px solid #1565c0;
}
.grid {
  stroke: #e6e6e6;
}
.hover {
  fill: #f1f4f8;
}
.swatch {
  width: 12px;
  height: 12px;
  border-radius: 3px;
  margin-right: 6px;
}
.key {
  width: 12px;
  height: 3px;
  margin-right: 6px;
}
.tip {
  position: absolute;
  top: 0;
  transform: translateX(-50%);
  padding: 6px 10px;
  background: #fff;
  border: 1px solid #ddd;
  border-radius: 6px;
  box-shadow: 0 2px 8px rgb(0 0 0 / 12%);
  pointer-events: none;
  white-space: nowrap;
}
</style>
