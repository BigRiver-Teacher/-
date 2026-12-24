<script setup lang="ts">
import { onMounted, ref, onBeforeUnmount, watch, onActivated } from 'vue'
import * as echarts from 'echarts'
import { grades, colors } from './risk'
const props = defineProps<{
  counts?: Record<string, number>
  dates?: string[]
  scores?: (number | null)[]
}>()
const frame = ref<HTMLDivElement>()
let chart: echarts.ECharts | undefined, observer: ResizeObserver | undefined
function render() {
  if (!chart) return
  const textStyle = { fontFamily: getComputedStyle(frame.value!).fontFamily }
  if (props.counts)
    chart.setOption(
      {
        textStyle,
        tooltip: { trigger: 'item' },
        legend: { orient: 'vertical', right: '4%', top: 'middle' },
        series: [
          {
            type: 'pie',
            center: ['28%', '50%'],
            radius: ['48%', '74%'],
            label: { show: false },
            itemStyle: { borderWidth: 2, borderColor: 'white' },
            data: Object.keys(grades).map((k) => ({
              name: grades[k],
              value: props.counts?.[k] || 0,
              itemStyle: { color: colors[k] },
            })),
          },
        ],
      },
      true,
    )
  else
    chart.setOption(
      {
        textStyle,
        tooltip: { trigger: 'axis' },
        grid: { top: 16, left: 36, right: 20, bottom: 35 },
        xAxis: {
          type: 'category',
          data: props.dates,
          axisLabel: { hideOverlap: true, formatter: (d: string) => d.slice(5, 10) },
        },
        yAxis: { type: 'value', min: 0, max: 100 },
        series: [
          {
            type: 'line',
            name: '风险分数',
            data: props.scores,
            lineStyle: { color: '#409eff' },
            itemStyle: { color: '#409eff' },
            areaStyle: { color: '#d9ecff' },
            symbolSize: 8,
          },
        ],
      },
      true,
    )
}
onMounted(() => {
  if (frame.value) {
    chart = echarts.init(frame.value)
    observer = new ResizeObserver(() => chart?.resize())
    observer.observe(frame.value)
    render()
  }
})
watch(() => [props.counts, props.dates, props.scores], render)
onActivated(() => chart?.resize())
onBeforeUnmount(() => {
  observer?.disconnect()
  chart?.dispose()
})
</script>
<template><div ref="frame" style="height: 204px; width: 100%" /></template>
