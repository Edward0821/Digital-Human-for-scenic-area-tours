/**
 * ECharts 统一封装（星号必选框架落实）。
 *
 * 按需引入：只注册用到的 chart / component / renderer（echarts 官方 tree-shaking
 * 方式），bundle 比全量 `import * as echarts from 'echarts'` 小一个量级——大屏
 * 只用柱状图 + 饼图，无需地图/词云等重型模块。
 *
 * useChart 返回带防泄漏三件套的实例句柄（对应考核点"ECharts 内存泄漏/动画重播/
 * 投屏适配"）：
 * 1. 单例复用：60s 轮询刷新走 setOption merge 原地更新，不重建实例——不重播
 *    入场动画，不累积 Canvas 上下文；
 * 2. resize 跟随：window 尺寸变化（投屏换分辨率/窗口拖动）自动 chart.resize()，
 *    组件卸载时解绑，防止闭包持住已销毁实例；
 * 3. 统一销毁：组件 onBeforeUnmount 调 dispose()，Canvas 上下文与事件全部释放。
 */
import { onBeforeUnmount } from 'vue'
import * as echarts from 'echarts/core'
import { BarChart, PieChart } from 'echarts/charts'
import { GridComponent, TooltipComponent, LegendComponent, TitleComponent } from 'echarts/components'
import { CanvasRenderer } from 'echarts/renderers'

echarts.use([BarChart, PieChart, GridComponent, TooltipComponent, LegendComponent, TitleComponent, CanvasRenderer])

/** 语义色与组件化标准 v1.0 一致：主色/成功/危险 */
export const CHART_COLORS = { primary: '#2f6fed', good: '#1fa667', bad: '#d93026' }

export function useChart(containerRef) {
  let chart = null
  const onResize = () => chart && chart.resize()

  /** 渲染/更新：首调 init，后续 setOption merge——只变数据不重建实例 */
  function render(option) {
    if (!containerRef.value) return
    if (!chart) {
      chart = echarts.init(containerRef.value)
      window.addEventListener('resize', onResize)
    }
    chart.setOption(option)
  }

  /** 组件卸载统一调用：解绑 resize + 销毁实例（防内存泄漏的兜底） */
  function dispose() {
    window.removeEventListener('resize', onResize)
    if (chart) {
      chart.dispose()
      chart = null
    }
  }

  onBeforeUnmount(dispose)
  return { render, dispose }
}
