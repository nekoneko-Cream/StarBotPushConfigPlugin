import { REPORT_GROUPS } from './configMigration.js'

export function reportPreviewModules (modules) {
  const result = {}
  for (const group of REPORT_GROUPS) {
    for (const key of [group.key, ...group.fields.map(field => field.key)]) {
      if (Object.prototype.hasOwnProperty.call(modules, key)) {
        result[key] = modules[key]
      }
    }
  }
  if (Array.isArray(modules.sequence)) {
    result.sequence = modules.sequence.filter(name => REPORT_GROUPS.some(group => group.sequence === name))
  }
  return result
}

export function reportPreviewDataImage (data) {
  if (!data) throw new Error('绘图接口未返回数据')
  if (data.empty) throw new Error(data.message || '当前所有报告模块均已关闭，未生成预览图')
  if (typeof data.dataUrl === 'string' && data.dataUrl.startsWith('data:image/png;base64,')) {
    return data.dataUrl
  }
  if (typeof data.base64Png === 'string' && /^iVBORw0KGgo[A-Za-z0-9+/]*={0,2}$/.test(data.base64Png)) {
    return 'data:image/png;base64,' + data.base64Png
  }
  throw new Error(data.message || '绘图接口未返回有效 PNG 图片')
}
