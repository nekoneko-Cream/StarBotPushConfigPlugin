// StarBot 3.0-beta12 push config migration and lossless editor-model adapter.
export const DEFAULT_TARGET_PLATFORM = 'qq-onebot'
export const REPORT_RANKING_MAX = 20
export const DEFAULT_RANKING_LIMIT = 5
export const DEFAULT_RECONNECT_MESSAGE = '检测到下播后短时间内重新开播,本次开播不再重复通知'

export const HANDLERS = {
  live_on: 'com.starlwr.bot.bilibili.handler.BilibiliLiveOnPushHandler',
  live_off: 'com.starlwr.bot.bilibili.handler.BilibiliLiveOffPushHandler',
  dynamic_update: 'com.starlwr.bot.bilibili.handler.BilibiliDynamicPushHandler'
}

export const LEGACY_EVENT_TO_HANDLER = {
  'com.starlwr.bot.bilibili.event.live.BilibiliLiveOnEvent': HANDLERS.live_on,
  'com.starlwr.bot.bilibili.event.live.BilibiliLiveOffEvent': HANDLERS.live_off,
  'com.starlwr.bot.bilibili.event.dynamic.BilibiliDynamicUpdateEvent': HANDLERS.dynamic_update
}

const LEGACY_EVENT_SIMPLE_TO_HANDLER = {
  BilibiliLiveOnEvent: HANDLERS.live_on,
  BilibiliLiveOffEvent: HANDLERS.live_off,
  BilibiliLiveReportEvent: HANDLERS.live_off,
  BilibiliDynamicUpdateEvent: HANDLERS.dynamic_update
}

export const DYNAMIC_TYPES = [
  { type: 'DYNAMIC_TYPE_AV', label: '投稿视频' },
  { type: 'DYNAMIC_TYPE_DRAW', label: '图文动态' },
  { type: 'DYNAMIC_TYPE_WORD', label: '纯文字动态' },
  { type: 'DYNAMIC_TYPE_FORWARD', label: '转发动态' },
  { type: 'DYNAMIC_TYPE_ARTICLE', label: '专栏文章' },
  { type: 'DYNAMIC_TYPE_COMMON_SQUARE', label: '通用卡片' },
  { type: 'DYNAMIC_TYPE_LIVE', label: '直播间分享' },
  { type: 'DYNAMIC_TYPE_LIVE_RCMD', label: '直播推荐' },
  { type: 'DYNAMIC_TYPE_PGC_UNION', label: '番剧 / 影视' },
  { type: 'DYNAMIC_TYPE_UGC_SEASON', label: '合集更新' }
]

const SECTIONS = ['live_on', 'live_off', 'live_report', 'dynamic_update']

const REPORT_MAP = {
  time: 'showLiveTime',
  fans_change: 'showFansChange',
  fans_medal_change: 'showFansMedalChange',
  guard_change: 'showGuardChange',
  danmu: 'showDanmuDetails',
  box: 'showBoxDetails',
  gift: 'showGiftDetails',
  sc: 'showSuperChatDetails',
  guard: 'showGuardDetails',
  danmu_ranking: 'danmuRankingLimit',
  box_ranking: 'boxRankingLimit',
  box_profit_ranking: 'boxProfitRankingLimit',
  gift_ranking: 'giftRankingLimit',
  sc_ranking: 'superChatRankingLimit',
  guard_list: 'showGuardList',
  box_profit_diagram: 'showBoxProfitGrowthChart',
  danmu_diagram: 'showDanmuInteractionChart',
  box_diagram: 'showBoxInteractionChart',
  gift_diagram: 'showGiftInteractionChart',
  sc_diagram: 'showSuperChatInteractionChart',
  danmu_cloud: 'showDanmuWordCloud'
}

// Official StarBot 3.0-beta12 48-field report schema (8 groups, 7 sequence items; includes 2 new guard charts, removes like/share)
const MODULE_GROUPS = {
  enableBasicInfo: ['showLiveArea', 'showLiveTitle', 'showLiveTime'],
  enableChangeInfo: ['showFansChange', 'showFansMedalChange', 'showGuardChange'],
  enableDanmuAnalysis: [
    'showDanmuDetails',
    'danmuRankingLimit',
    'showDanmuGrowthChart',
    'showDanmuInteractionChart',
    'showDanmuTypeDistributionChart',
    'showDanmuSenderDistributionChart',
    'showDanmuWordCloud'
  ],
  enableBoxAnalysis: [
    'showBoxDetails',
    'showBoxProfitDetails',
    'boxRankingLimit',
    'boxProfitRankingLimit',
    'showBoxGrowthChart',
    'showBoxInteractionChart',
    'showBoxProfitGrowthChart',
    'showBoxProfitInteractionChart',
    'showBoxProfitDistributionChart',
    'showBoxGiftDistributionChart'
  ],
  enableGiftAnalysis: [
    'showGiftDetails',
    'giftRankingLimit',
    'showGiftGrowthChart',
    'showGiftInteractionChart',
    'showGiftTypeDistributionChart'
  ],
  enableSuperChatAnalysis: [
    'showSuperChatDetails',
    'superChatRankingLimit',
    'showSuperChatGrowthChart',
    'showSuperChatInteractionChart'
  ],
  enableGuardAnalysis: [
    'showGuardDetails',
    'showGuardList',
    'showGuardOperateTypeMonthDistributionChart',
    'showGuardOperateTypeUserDistributionChart'
  ],
  enableEnterRoomAnalysis: [
    'showEnterRoomDetails',
    'showEnterRoomGrowthChart',
    'showEnterRoomInteractionChart'
  ]
}

const SEQUENCE = [
  'changeInfo',
  'danmuAnalysis',
  'boxAnalysis',
  'giftAnalysis',
  'superChatAnalysis',
  'guardAnalysis',
  'enterRoomAnalysis'
]

const REMOVED_BETA10_FIELDS = new Set([
  'enableLikeAnalysis',
  'showLikeDetails',
  'likeRankingLimit',
  'showLikeGrowthChart',
  'showLikeInteractionChart',
  'enableShareAnalysis',
  'showShareDetails',
  'showShareGrowthChart',
  'showShareInteractionChart'
])

const REMOVED_BETA10_SEQUENCE = new Set(['likeAnalysis', 'shareAnalysis'])

const REPORT_LABELS = {
  enableBasicInfo: '基本信息',
  showLiveArea: '直播分区',
  showLiveTitle: '直播标题',
  showLiveTime: '直播时长',
  enableChangeInfo: '数据变动',
  showFansChange: '粉丝变动',
  showFansMedalChange: '粉丝团变动',
  showGuardChange: '大航海变动',
  enableDanmuAnalysis: '弹幕分析',
  showDanmuDetails: '弹幕数据',
  danmuRankingLimit: '弹幕榜',
  showDanmuGrowthChart: '弹幕累计曲线',
  showDanmuInteractionChart: '弹幕互动曲线',
  showDanmuTypeDistributionChart: '弹幕类型分布',
  showDanmuSenderDistributionChart: '弹幕发送者分布',
  showDanmuWordCloud: '弹幕词云',
  enableBoxAnalysis: '盲盒分析',
  showBoxDetails: '盲盒数据',
  showBoxProfitDetails: '盲盒盈亏数据',
  boxRankingLimit: '盲盒榜',
  boxProfitRankingLimit: '盲盒盈亏榜',
  showBoxGrowthChart: '盲盒累计曲线',
  showBoxInteractionChart: '盲盒互动曲线',
  showBoxProfitGrowthChart: '盲盒盈亏累计曲线',
  showBoxProfitInteractionChart: '盲盒盈亏互动曲线',
  showBoxProfitDistributionChart: '盲盒盈亏分布',
  showBoxGiftDistributionChart: '盲盒礼物分布',
  enableGiftAnalysis: '礼物分析',
  showGiftDetails: '礼物数据',
  giftRankingLimit: '礼物榜',
  showGiftGrowthChart: '礼物累计曲线',
  showGiftInteractionChart: '礼物互动曲线',
  showGiftTypeDistributionChart: '礼物类型分布',
  enableSuperChatAnalysis: 'SC 分析',
  showSuperChatDetails: 'SC 数据',
  superChatRankingLimit: 'SC 榜',
  showSuperChatGrowthChart: 'SC 累计曲线',
  showSuperChatInteractionChart: 'SC 互动曲线',
  enableGuardAnalysis: '大航海分析',
  showGuardDetails: '大航海数据',
  showGuardList: '开通大航海名单',
  showGuardOperateTypeMonthDistributionChart: '开通类型分布（按月）',
  showGuardOperateTypeUserDistributionChart: '开通类型分布（按人数）',
  enableEnterRoomAnalysis: '进房分析',
  showEnterRoomDetails: '进房数据',
  showEnterRoomGrowthChart: '进房累计曲线',
  showEnterRoomInteractionChart: '进房互动曲线'
}

export const REPORT_GROUPS = Object.entries(MODULE_GROUPS).map(([key, fields]) => ({
  key,
  label: REPORT_LABELS[key],
  sequence: key === 'enableBasicInfo' ? null : key.slice(6, 7).toLowerCase() + key.slice(7),
  fields: fields.map(fieldKey => ({
    key: fieldKey,
    label: REPORT_LABELS[fieldKey],
    ranking: /Limit$/.test(fieldKey)
  }))
}))

const REPORT_FIELDS = Object.entries(MODULE_GROUPS).flatMap(([group, fields]) => [group, ...fields])
const reportFieldDefault = field => field === 'sequence' ? SEQUENCE : /Limit$/.test(field) ? 0 : false

const DEFAULT_TEXT = {
  live_on: '{uname} 正在直播 {title}\n{url}{next}{cover}',
  live_off: '{uname} 直播结束了{next}{picture}',
  dynamic_update: '{uname} {action}\n{url}{next}{picture}'
}

const clone = value => JSON.parse(JSON.stringify(value))
const equal = (a, b) => JSON.stringify(a) === JSON.stringify(b)
const own = (obj, key) => Object.prototype.hasOwnProperty.call(obj, key)

const object = (value, path) => {
  if (!value || typeof value !== 'object' || Array.isArray(value)) throw new Error(path + ' 必须是对象')
}
const array = (value, path) => {
  if (!Array.isArray(value)) throw new Error(path + ' 必须是数组')
}
const flag = (value, fallback, path) => {
  if (value == null) return fallback
  if (typeof value !== 'boolean') throw new Error(path + ' 必须是布尔值')
  return value
}
const stringList = (value, path) => {
  if (value == null) return []
  array(value, path)
  return value.map(v => String(v || '').trim()).filter(Boolean)
}

export function normalizeIdentifier (value, kind = 'uid') {
  if (typeof value === 'number' && !Number.isSafeInteger(value)) {
    throw new Error(kind + ' 超出 JavaScript 安全整数精度，请以字符串填写')
  }
  if (typeof value !== 'number' && typeof value !== 'string') {
    throw new Error(kind + ' 格式不正确')
  }
  const text = String(value).trim()
  const pattern = kind === 'uid' || kind === 'num' || kind === 'id' ? /^\d{1,20}$/ : /^\d{5,20}$/
  if (!pattern.test(text) || /^0+$/.test(text)) {
    throw new Error(kind + ' 格式不正确')
  }
  const digits = text.replace(/^0+/, '')
  if (digits.length > 19 || (digits.length === 19 && digits > '9223372036854775807')) {
    throw new Error(kind + ' 超出 StarBot Long 编号范围')
  }
  return digits
}

function parseInput (input) {
  if (typeof input !== 'string') {
    const inspect = value => {
      if (typeof value === 'number' && (!Number.isFinite(value) || Math.abs(value) > Number.MAX_SAFE_INTEGER)) {
        throw new Error('数值超出 JavaScript 安全精度范围，请使用原始 JSON 或字符串编号')
      }
      if (value && typeof value === 'object') Object.values(value).forEach(inspect)
    }
    inspect(input)
    return clone(input)
  }
  const text = input.replace(/^\uFEFF/, '').trim()
  let protectedJson = ''
  const stack = []
  const valuePath = () => {
    if (!stack.length) return []
    const parent = stack[stack.length - 1]
    return parent.path.concat(parent.kind === 'array' ? parent.index : parent.key)
  }
  const isIdentifierPath = path => {
    if (typeof path[0] !== 'number') return false
    if (path.length === 2) return path[1] === 'uid' || path[1] === 'qq'
    if (path.length === 4) return typeof path[2] === 'number' && ((path[1] === 'targets' && path[3] === 'num') || (path[1] === 'ups' && path[3] === 'uid'))
    return path.length === 6 && path[1] === 'ups' && typeof path[2] === 'number' && path[3] === 'targets' && typeof path[4] === 'number' && path[5] === 'id'
  }
  for (let i = 0; i < text.length;) {
    if (text[i] === '"') {
      const start = i++
      while (i < text.length) {
        if (text[i] === '\\') i += 2
        else if (text[i++] === '"') break
      }
      const token = text.slice(start, i)
      if (/^\s*:/.test(text.slice(i)) && stack.length) stack[stack.length - 1].key = JSON.parse(token)
      protectedJson += token
    } else if (text[i] === '-' || /\d/.test(text[i])) {
      const match = text.slice(i).match(/^-?(?:0|[1-9]\d*)(?:\.\d+)?(?:[eE][+-]?\d+)?/)
      if (!match) throw new Error('JSON 格式不正确')
      const token = match[0]
      const value = Number(token)
      if (!Number.isFinite(value) || Math.abs(value) > Number.MAX_SAFE_INTEGER) {
        const path = valuePath()
        if (!/^-?\d+$/.test(token) || !isIdentifierPath(path)) {
          throw new Error('参数 ' + path.join('.') + ' 的数值超出 JavaScript 安全精度范围，请使用字符串表示')
        }
        protectedJson += JSON.stringify(token)
      } else {
        protectedJson += token
      }
      i += token.length
    } else {
      const character = text[i]
      if (character === '[' || character === '{') {
        stack.push({ kind: character === '[' ? 'array' : 'object', path: valuePath(), index: 0, key: null })
      } else if (character === ']' || character === '}') {
        stack.pop()
      } else if (character === ',' && stack.length) {
        const parent = stack[stack.length - 1]
        if (parent.kind === 'array') parent.index++
        else parent.key = null
      }
      protectedJson += text[i++]
    }
  }
  return JSON.parse(protectedJson)
}

export function migratePlaceholders (text) {
  return String(text == null ? '' : text)
    .replace(/\{at(\d+)\}/g, '{at=$1}')
    .replace(/\{urlpic=/g, '{image_url=')
    .replace(/\{pathpic=/g, '{image_path=')
    .replace(/\{base64pic=/g, '{image_base64=')
}

function extractBeta12AtAll (rawMessage, isGroup, warnings) {
  const text = migratePlaceholders(rawMessage)
  const hasAtAll = /\{atall\}|\{at=all\}/.test(text)
  if (!hasAtAll) {
    return { at_all: false, message: text }
  }
  const stripped = text
    .replace(/(?:\{atall\}|\{at=all\})(?:\r?\n|\{next\})?/g, '')
    .replace(/^(?:\r?\n)+/, '')
  if (!isGroup) {
    if (warnings) warnings.push('好友推送目标不支持 @全体成员，已自动移除 {atall} 并关闭 at_all')
    return { at_all: false, message: stripped }
  }
  return { at_all: true, message: stripped }
}

function reportDefaults () {
  const modules = { sequence: SEQUENCE.slice() }
  Object.entries(MODULE_GROUPS).forEach(([group, fields]) => {
    modules[group] = true
    fields.forEach(field => {
      modules[field] = /Limit$/.test(field) ? DEFAULT_RANKING_LIMIT : true
    })
  })
  return modules
}

function cleanBeta12ReportModules (rawModules, warnings) {
  const modules = clone(rawModules || {})
  let removedAny = false
  REMOVED_BETA10_FIELDS.forEach(field => {
    if (own(modules, field)) {
      delete modules[field]
      removedAny = true
    }
  })
  if (Array.isArray(modules.sequence)) {
    const before = modules.sequence.length
    modules.sequence = modules.sequence.filter(name => !REMOVED_BETA10_SEQUENCE.has(name))
    if (modules.sequence.length !== before) removedAny = true
  }
  if (removedAny && warnings) {
    warnings.push('已自动清理 3.0-beta12 已移除的点赞/分享分析报告字段（likeAnalysis / shareAnalysis）')
  }
  return modules
}

function validateReportModules (modules) {
  object(modules, '报告 modules')
  REPORT_FIELDS.forEach(field => {
    if (modules[field] == null) return
    if (/Limit$/.test(field)) {
      if (!Number.isInteger(modules[field]) || modules[field] < 0 || modules[field] > 2147483647) {
        throw new Error('报告 ' + field + ' 必须是 0 到 2147483647 的整数')
      }
    } else {
      flag(modules[field], false, '报告 ' + field)
    }
  })
  if (modules.sequence != null) {
    array(modules.sequence, '报告 sequence')
    if (modules.sequence.some(name => typeof name !== 'string' || !name.trim())) {
      throw new Error('报告模块顺序必须是非空名称数组')
    }
  }
}

export function createLiveReportEditor (section = null) {
  const result = section ? clone(section) : fromReportModules(reportDefaults(), true)
  const modules = cleanBeta12ReportModules(result.modules || reportModules(result))
  validateReportModules(modules)
  result.modules = clone(modules)
  ;[...REPORT_FIELDS, 'sequence'].forEach(field => {
    if (result.modules[field] == null) result.modules[field] = clone(reportFieldDefault(field))
  })
  return result
}

function validateSection (section, key, path, legacy = true) {
  if (section == null) return null
  object(section, path)
  section.enabled = flag(section.enabled, !legacy, path + '.enabled')
  if (key !== 'live_report') {
    if (section.message == null) section.message = legacy ? '' : DEFAULT_TEXT[key]
    if (typeof section.message !== 'string') throw new Error(path + '.message 必须是字符串')
    section.at_all = flag(section.at_all, false, path + '.at_all')
    if (key === 'live_on') {
      if (section.reconnect_message != null && typeof section.reconnect_message !== 'string') {
        throw new Error(path + '.reconnect_message 必须是字符串')
      }
    }
    if (key === 'dynamic_update') {
      section.white_list = stringList(section.white_list, path + '.white_list')
      section.black_list = stringList(section.black_list, path + '.black_list')
      section.only_self_origin = flag(section.only_self_origin, false, path + '.only_self_origin')
    }
  } else {
    if (section.modules != null) validateReportModules(section.modules)
    Object.keys(REPORT_MAP).forEach(field => {
      if (section[field] == null) section[field] = /_ranking$/.test(field) ? 0 : false
      if (/_ranking$/.test(field)) {
        if (!Number.isSafeInteger(section[field]) || section[field] < 0) throw new Error(path + '.' + field + ' 必须是非负整数')
      } else {
        flag(section[field], false, path + '.' + field)
      }
    })
    for (const field of ['logo', 'logo_base64']) {
      if (section[field] != null && typeof section[field] !== 'string') throw new Error(path + '.' + field + ' 必须是字符串')
    }
    if (section.guard_diagram != null) flag(section.guard_diagram, false, path + '.guard_diagram')
  }
  return section
}

function warnReport (report, warnings) {
  if (!report) return
  for (const field of ['logo', 'logo_base64', 'guard_diagram']) {
    if (report[field]) warnings.push('3.0-beta12 直播报告不支持旧版 ' + field + ' 字段，已忽略')
  }
}

function reportModules (report, base, initial) {
  const modules = base ? cleanBeta12ReportModules(base) : reportDefaults()
  if (!base) {
    Object.keys(modules).forEach(field => {
      if (field !== 'sequence') modules[field] = /Limit$/.test(field) ? 0 : false
    })
  }
  const changedGroups = new Set()
  Object.entries(REPORT_MAP).forEach(([old, current]) => {
    if (!initial || report[old] !== initial[old]) {
      modules[current] = report[old]
      Object.entries(MODULE_GROUPS).forEach(([group, fields]) => {
        if (fields.includes(current)) changedGroups.add(group)
      })
    }
  })
  if (!initial || report.box !== initial.box) modules.showBoxProfitDetails = report.box
  changedGroups.forEach(group => {
    modules[group] = MODULE_GROUPS[group].some(field => Boolean(modules[field]))
    if (modules[group] && group !== 'enableBasicInfo') {
      const name = group.slice(6, 7).toLowerCase() + group.slice(7)
      if (!modules.sequence) modules.sequence = SEQUENCE.slice()
      array(modules.sequence, '报告 modules.sequence')
      if (!modules.sequence.includes(name)) modules.sequence.push(name)
    }
  })
  if (report.modules) {
    const cleaned = cleanBeta12ReportModules(report.modules)
    validateReportModules(cleaned)
    ;[...REPORT_FIELDS, 'sequence'].forEach(field => {
      const value = cleaned[field]
      if (value == null) return
      const previous = initial && initial.modules && initial.modules[field]
      if (!initial || !equal(value, previous == null ? reportFieldDefault(field) : previous)) {
        modules[field] = clone(value)
      }
    })
  }
  return modules
}

function fromReportModules (rawModules, enabled, warnings) {
  const modules = cleanBeta12ReportModules(rawModules, warnings)
  validateReportModules(modules)
  const report = { enabled, logo: '', guard_diagram: false, modules: clone(modules) }
  ;[...REPORT_FIELDS, 'sequence'].forEach(field => {
    if (report.modules[field] == null) report.modules[field] = clone(reportFieldDefault(field))
  })
  Object.entries(REPORT_MAP).forEach(([old, current]) => {
    const group = Object.entries(MODULE_GROUPS).find(([, fields]) => fields.includes(current))[0]
    report[old] = !modules[group]
      ? (/_ranking$/.test(old) ? 0 : false)
      : (modules[current] == null ? (/_ranking$/.test(old) ? 0 : false) : modules[current])
  })
  return validateSection(report, 'live_report', 'live_report', false)
}

function targetType (value) {
  if (value !== 0 && value !== 1) throw new Error('推送目标 type 必须是 0（好友）或 1（群）')
  return value
}

function normalizeLegacy (input) {
  array(input, '配置根节点')
  const bots = clone(input)
  const seen = new Set()
  bots.forEach(bot => {
    object(bot, '机器人')
    bot.qq = normalizeIdentifier(bot.qq, 'qq')
    if (seen.has(String(bot.qq))) throw new Error('重复机器人 QQ: ' + bot.qq)
    seen.add(String(bot.qq))
    array(bot.ups, '机器人 ups')
    bot.ups.forEach(up => {
      object(up, '主播')
      up.uid = normalizeIdentifier(up.uid, 'uid')
      if (up.targets == null) up.targets = []
      array(up.targets, '主播 targets')
      up.targets.forEach(target => {
        object(target, '推送目标')
        target.type = targetType(own(target, 'type') ? target.type : 1)
        target.id = normalizeIdentifier(target.id, 'id')
        SECTIONS.forEach(key => { target[key] = validateSection(target[key], key, key, true) })
      })
    })
  })
  return bots
}

function resolveMessageHandler (message, extraEventMap = null) {
  if (message.handler != null && typeof message.handler !== 'string') {
    throw new Error('消息 handler 必须是字符串')
  }
  if (message.event != null && typeof message.event !== 'string') {
    throw new Error('消息 event 必须是字符串')
  }
  const rawHandler = typeof message.handler === 'string' ? message.handler.trim() : ''
  const rawEvent = typeof message.event === 'string' ? message.event.trim() : ''
  if (rawHandler) {
    return { handler: rawHandler, migratedFromEvent: false, hadRedundantEvent: own(message, 'event') }
  }
  if (rawEvent) {
    const simpleName = rawEvent.slice(rawEvent.lastIndexOf('.') + 1)
    const mapped = LEGACY_EVENT_TO_HANDLER[rawEvent] ||
      (extraEventMap && extraEventMap[rawEvent]) ||
      LEGACY_EVENT_SIMPLE_TO_HANDLER[simpleName]
    if (!mapped) {
      throw new Error('消息缺少 handler，且无法识别旧版 event: ' + rawEvent)
    }
    return { handler: mapped, migratedFromEvent: true, hadRedundantEvent: false }
  }
  throw new Error('消息 handler 不能为空')
}

function rebuildMessageWithHandler (original, handler) {
  const rebuilt = { handler }
  if (own(original, 'enabled')) rebuilt.enabled = original.enabled
  if (own(original, 'params')) rebuilt.params = original.params
  Object.keys(original).forEach(key => {
    if (key !== 'handler' && key !== 'event' && key !== 'enabled' && key !== 'params') {
      rebuilt[key] = original[key]
    }
  })
  return rebuilt
}

function nativeToEditor (users, warnings, options = {}) {
  let migratedEventCount = 0
  let cleanedEventCount = 0
  const extraEventMap = options && options.eventToHandlerMap ? options.eventToHandlerMap : null
  const ups = users.map(rawUser => {
    object(rawUser, '主播')
    const uid = normalizeIdentifier(rawUser.uid, 'uid')
    if (typeof rawUser.platform !== 'string' || !rawUser.platform.trim()) throw new Error('主播 platform 不能为空')
    if (own(rawUser, 'enabled')) flag(rawUser.enabled, true, '主播 enabled')
    if (own(rawUser, 'targets')) array(rawUser.targets, '主播 targets')
    const normalizedUser = clone(rawUser)
    normalizedUser.uid = uid
    const up = {
      uid,
      platform: rawUser.platform,
      enabled: flag(rawUser.enabled, true, '主播 enabled'),
      targets: [],
      _v3: normalizedUser
    }
    up.targets = (rawUser.targets || []).map(rawTarget => {
      object(rawTarget, '推送目标')
      if (typeof rawTarget.platform !== 'string' || !rawTarget.platform.trim()) throw new Error('目标 platform 不能为空')
      targetType(rawTarget.type)
      const num = normalizeIdentifier(rawTarget.num, 'num')
      if (own(rawTarget, 'enabled')) flag(rawTarget.enabled, true, '目标 enabled')
      if (own(rawTarget, 'messages')) array(rawTarget.messages, '目标 messages')
      const normalizedTarget = clone(rawTarget)
      normalizedTarget.num = num
      const target = {
        platform: rawTarget.platform,
        enabled: flag(rawTarget.enabled, true, '目标 enabled'),
        type: rawTarget.type,
        id: num,
        customCount: 0,
        _v3: normalizedTarget,
        _bindings: {}
      }
      SECTIONS.forEach(key => { target[key] = null })
      ;(normalizedTarget.messages || []).forEach((rawMessage, index) => {
        object(rawMessage, '消息')
        const resolved = resolveMessageHandler(rawMessage, extraEventMap)
        let message = rawMessage
        if (resolved.migratedFromEvent) {
          message = rebuildMessageWithHandler(rawMessage, resolved.handler)
          normalizedTarget.messages[index] = message
          migratedEventCount++
        } else if (resolved.hadRedundantEvent) {
          delete message.event
          message.handler = resolved.handler
          cleanedEventCount++
        } else {
          message.handler = resolved.handler
        }
        if (message.params != null) object(message.params, '消息 params')
        const enabled = flag(message.enabled, true, '消息 enabled')
        const key = Object.keys(HANDLERS).find(k => HANDLERS[k] === message.handler)
        if (!key || rawUser.platform !== 'bilibili') {
          target.customCount++
          return
        }
        const params = message.params || {}
        const text = params.message == null ? DEFAULT_TEXT[key] : params.message
        if (typeof text !== 'string') throw new Error('消息 params.message 必须是字符串')
        const atAll = flag(params.at_all, false, 'params.at_all')

        if (key === 'live_off' && text.includes('{picture}')) {
          let bound = false
          if (target.live_report == null) {
            if (params.modules != null) object(params.modules, 'params.modules')
            target.live_report = fromReportModules(params.modules || reportDefaults(), enabled, warnings)
            if (params.modules != null) {
              message.params.modules = cleanBeta12ReportModules(params.modules, null)
            }
            target._bindings.live_report = index
            bound = true
          }
          const plain = text.split('{next}').map(part => part.replace(/\{picture\}/g, '')).filter(Boolean).join('{next}')
          if (plain && target.live_off == null) {
            target.live_off = { enabled, at_all: atAll, message: plain }
            target._bindings.live_off = index
            bound = true
          }
          if (!bound) target.customCount++
        } else if (target[key] == null) {
          if (key === 'live_on') {
            target.live_on = {
              enabled,
              at_all: atAll,
              message: text,
              reconnect_message: typeof params.reconnect_message === 'string' ? params.reconnect_message : DEFAULT_RECONNECT_MESSAGE
            }
          } else if (key === 'live_off') {
            target.live_off = { enabled, at_all: atAll, message: text }
          } else if (key === 'dynamic_update') {
            target.dynamic_update = {
              enabled,
              at_all: atAll,
              message: text,
              white_list: stringList(params.white_list, 'params.white_list'),
              black_list: stringList(params.black_list, 'params.black_list'),
              only_self_origin: flag(params.only_self_origin, false, 'params.only_self_origin')
            }
          }
          target._bindings[key] = index
        } else {
          target.customCount++
        }
      })
      target._initial = {}
      SECTIONS.forEach(key => { target._initial[key] = clone(target[key]) })
      return target
    })
    return up
  })
  if (migratedEventCount > 0) {
    warnings.push('检测到旧版 StarBot 3.0 的 event 字段格式，已自动将 ' + migratedEventCount + ' 条消息升级为 3.0-beta12 的 handler 字段')
  }
  if (cleanedEventCount > 0) {
    warnings.push('已自动清理 ' + cleanedEventCount + ' 条消息中冗余的旧版 event 字段')
  }
  return {
    groups: users.length ? [{ ups }] : [],
    upgradedLegacyV3: migratedEventCount > 0 || cleanedEventCount > 0
  }
}

function makeMessage (key, section, targetTypeValue, base, initial, warnings) {
  const message = base ? clone(base) : { handler: HANDLERS[key === 'live_report' ? 'live_off' : key] }
  if (!base || !initial || section.enabled !== initial.enabled) {
    message.enabled = section.enabled
  }
  const params = base && base.params ? clone(base.params) : { at_all: false }
  if (key === 'live_report') {
    params.at_all = false
    params.message = '{picture}'
    params.modules = reportModules(section, base ? params.modules || reportDefaults() : null, initial)
  } else {
    const isGroup = targetTypeValue === 1
    const extracted = extractBeta12AtAll(section.message, isGroup, warnings)
    params.at_all = isGroup ? Boolean(section.at_all || extracted.at_all) : false
    params.message = extracted.message
    if (key === 'live_on') {
      const reconnect = typeof section.reconnect_message === 'string' ? section.reconnect_message : DEFAULT_RECONNECT_MESSAGE
      params.reconnect_message = reconnect
    } else if (key === 'dynamic_update') {
      params.white_list = stringList(section.white_list, 'white_list')
      params.black_list = stringList(section.black_list, 'black_list')
      params.only_self_origin = Boolean(section.only_self_origin)
    }
  }
  message.params = params
  return message
}

function exportTarget (target, platform, warnings) {
  targetType(target.type)
  const num = normalizeIdentifier(target.id, 'num')
  SECTIONS.forEach(key => { validateSection(target[key], key, key, false) })
  warnReport(target.live_report, warnings)
  const raw = target._v3
  const route = target.platform == null ? (raw ? raw.platform : platform) : target.platform
  if (typeof route !== 'string' || !route.trim()) {
    throw new Error('推送目标发送平台 platform 不能为空，请填写部署中配置的发送器名称')
  }
  const result = raw
    ? clone(raw)
    : { platform: route, type: target.type, num, enabled: flag(target.enabled, true, '目标 enabled'), messages: [] }
  result.platform = route
  if (!raw || (target.enabled != null && target.enabled !== flag(raw.enabled, true, '目标 enabled'))) {
    result.enabled = flag(target.enabled, true, '目标 enabled')
  }
  result.type = target.type
  result.num = num

  if (!raw) {
    SECTIONS.forEach(key => {
      if (target[key]) {
        result.messages.push(makeMessage(key, target[key], target.type, null, null, warnings))
      }
    })
    return result
  }

  const original = raw.messages || []
  const bindings = target._bindings || {}
  const initial = target._initial || {}
  const replacements = new Map()
  const appended = []
  const handled = new Set()

  SECTIONS.forEach(key => {
    if (handled.has(key) || equal(target[key], initial[key])) return
    const index = bindings[key]
    const sharesOff = (key === 'live_off' || key === 'live_report') && bindings.live_off != null && bindings.live_off === bindings.live_report
    if (sharesOff) {
      const messages = []
      for (const section of ['live_off', 'live_report']) {
        handled.add(section)
        if (target[section]) {
          const msg = makeMessage(section, target[section], target.type, original[index], initial[section], warnings)
          msg.enabled = target[section].enabled
          messages.push(msg)
        }
      }
      replacements.set(index, messages)
    } else {
      handled.add(key)
      const messages = target[key]
        ? [makeMessage(key, target[key], target.type, original[index], initial[key], warnings)]
        : []
      const source = original[index]
      const sourceParams = (source && source.params) || {}
      const text = sourceParams.message == null ? DEFAULT_TEXT.live_off : sourceParams.message
      if (source && (key === 'live_off' || key === 'live_report') && text.includes('{picture}')) {
        const hiddenText = key === 'live_report'
          ? text.split('{next}').map(part => part.replace(/\{picture\}/g, '')).filter(Boolean).join('{next}')
          : text.split('{next}').map(part => (part.match(/\{picture\}/g) || []).join('')).filter(Boolean).join('{next}')
        if (hiddenText) {
          const hidden = clone(source)
          if (!hidden.params) hidden.params = {}
          hidden.params.message = hiddenText
          if (key === 'live_report') messages.unshift(hidden)
          else messages.push(hidden)
        }
      }
      if (index != null) replacements.set(index, messages)
      else appended.push(...messages)
    }
  })

  if (replacements.size || appended.length) {
    result.messages = []
    original.forEach((message, index) => {
      result.messages.push(...(replacements.has(index) ? replacements.get(index) : [clone(message)]))
    })
    result.messages.push(...appended)
  }
  return result
}

function uniqueUsers (users) {
  const result = []
  const map = new Map()
  users.forEach(user => {
    const key = user.platform + ':' + String(user.uid)
    if (!map.has(key)) {
      map.set(key, user)
      result.push(user)
    } else {
      const existing = map.get(key)
      const { targets: a, ...left } = existing
      const { targets: b, ...right } = user
      if (!equal(left, right)) throw new Error('重复主播的配置冲突: ' + key)
      existing.targets = [...(a || []), ...(b || [])]
    }
  })
  result.forEach(user => {
    const targets = new Map()
    const filtered = []
    ;(user.targets || []).forEach(target => {
      const key = target.platform + ':' + target.type + ':' + String(target.num)
      if (targets.has(key)) {
        if (!equal(targets.get(key), target)) throw new Error('重复推送目标的配置冲突: ' + key)
      } else {
        targets.set(key, target)
        filtered.push(target)
      }
    })
    if (own(user, 'targets')) user.targets = filtered
  })
  return result
}

export function exportConfig (bots, options = {}) {
  array(bots, '机器人')
  const warnings = []
  const activeBots = bots.filter(bot => bot.ups.some(up => !up._v3 && up.targets.length))
  const platform = options.targetPlatform || (activeBots.length <= 1 ? DEFAULT_TARGET_PLATFORM : '')
  const routes = new Map()
  bots.forEach(bot => {
    if (bot.ups.some(up => !up._v3 && up.targets.length)) {
      const route = (options.botPlatforms || {})[bot.qq] || platform
      if (typeof route !== 'string' || !route.trim()) {
        throw new Error('旧配置的机器人发送平台不能为空，请填写 botPlatforms 或 targetPlatform')
      }
      if (routes.has(route) && routes.get(route) !== String(bot.qq)) {
        throw new Error('多个机器人不能合并至同一个发送平台，请为每个机器人分别指定发送平台')
      }
      routes.set(route, String(bot.qq))
    }
  })
  const users = []
  bots.forEach(bot => {
    const route = (options.botPlatforms || {})[bot.qq] || platform
    bot.ups.forEach(up => {
      const uid = normalizeIdentifier(up.uid, 'uid')
      array(up.targets, '主播 targets')
      const user = up._v3
        ? clone(up._v3)
        : { uid, platform: up.platform || 'bilibili', enabled: flag(up.enabled, true, '主播 enabled'), targets: [] }
      user.uid = uid
      if (up.targets.length || own(user, 'targets')) {
        user.targets = up.targets.map(target => exportTarget(target, route, warnings))
      }
      users.push(user)
    })
  })
  return { config: uniqueUsers(users), warnings: [...new Set(warnings)] }
}

export function importUserConfig (input, options = {}) {
  const data = parseInput(input)
  array(data, '配置根节点')
  data.forEach(item => object(item, '配置项'))
  const old = data.map(item => own(item, 'qq') || own(item, 'ups'))
  if (old.some(Boolean) && old.some(value => !value)) throw new Error('不能混合导入 2.0 和 3.0 配置')

  if (old.some(Boolean)) {
    const bots = normalizeLegacy(data)
    const activeBots = bots.filter(bot => bot.ups.some(up => up.targets.length))
    const targetPlatform = options.targetPlatform || (activeBots.length <= 1 ? options.defaultTargetPlatform || DEFAULT_TARGET_PLATFORM : '')
    const missing = activeBots.filter(bot => !((options.botPlatforms || {})[bot.qq] || targetPlatform))
    if (missing.length) {
      return {
        version: 2,
        users: null,
        requiredPlatforms: missing.map(bot => ({ qq: bot.qq, platform: '' })),
        legacy: bots,
        warnings: []
      }
    }
    const migrated = exportConfig(bots, { ...options, targetPlatform })
    const result = importUserConfig(migrated.config)
    return { ...result, version: 2, warnings: [...new Set([...migrated.warnings, ...result.warnings])] }
  }

  const warnings = []
  const { groups, upgradedLegacyV3 } = nativeToEditor(data, warnings, options)
  const users = groups.length ? groups[0].ups : []
  exportUserConfig(users)
  return { version: 3, upgradedLegacyV3, users, warnings: [...new Set(warnings)] }
}

export function exportUserConfig (users) {
  array(users, '主播列表')
  const warnings = []
  const config = users.map(up => {
    object(up, '主播')
    const uid = normalizeIdentifier(up.uid, 'uid')
    if (typeof up.platform !== 'string' || !up.platform.trim()) throw new Error('主播平台 platform 不能为空')
    const enabled = flag(up.enabled, true, '主播 enabled')
    array(up.targets, '主播 targets')
    const raw = up._v3
    const user = raw ? clone(raw) : { uid, platform: up.platform, enabled, targets: [] }
    user.uid = uid
    user.platform = up.platform
    if (!raw || enabled !== flag(raw.enabled, true, '主播 enabled')) user.enabled = enabled
    if (up.targets.length || own(user, 'targets')) {
      user.targets = up.targets.map(target => exportTarget(target, target.platform, warnings))
    }
    return user
  })
  return { config: uniqueUsers(config), warnings: [...new Set(warnings)] }
}
