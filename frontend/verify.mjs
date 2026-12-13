import assert from 'node:assert/strict'
import { readFile } from 'node:fs/promises'
import vm from 'node:vm'
import { resolve, dirname } from 'node:path'
import { fileURLToPath } from 'node:url'
import { importUserConfig, exportUserConfig, REPORT_GROUPS } from './configMigration.js'

const __dirname = dirname(fileURLToPath(import.meta.url))
const pluginRoot = resolve(__dirname, '..')

// 1. Verify beta12 schema in configMigration.js (8 groups, 48 fields, 2 new guard charts, 0 beta10 like/share)
assert.equal(REPORT_GROUPS.length, 8, 'Expected 8 beta12 report groups')
const allKeys = REPORT_GROUPS.flatMap(g => [g.key, ...g.fields.map(f => f.key)])
assert.equal(allKeys.length, 47, 'Expected 47 boolean/int report keys (+ sequence = 48 fields)')
assert.ok(allKeys.includes('showGuardOperateTypeMonthDistributionChart'))
assert.ok(allKeys.includes('showGuardOperateTypeUserDistributionChart'))
assert.ok(!allKeys.includes('enableLikeAnalysis'))
assert.ok(!allKeys.includes('enableShareAnalysis'))

// 2. Verify StarBot 2.0 config with 16-digit UID and {atall}\n converts losslessly to beta12
const sampleV2 = JSON.stringify([
  {
    qq: 123456789,
    ups: [
      {
        uid: 22637261,
        targets: [
          {
            type: 1,
            id: 987654321,
            live_on: { enabled: true, message: '{atall}\n『{uname} 』开播啦！{title}\n{url}{next}{cover}' },
            live_off: { enabled: true, message: '{uname} 直播结束了' },
            live_report: { enabled: true, time: true, danmu: true, danmu_ranking: 5, guard_list: true },
            dynamic_update: { enabled: true, message: '{uname} {action}\n{url}{next}{picture}' }
          }
        ]
      },
      {
        uid: 3546824098974101,
        targets: [
          {
            type: 0,
            id: 555666777,
            live_report: { enabled: true, time: true, gift: true, gift_ranking: 5 }
          }
        ]
      }
    ]
  }
])
const v2Res = importUserConfig(sampleV2, { defaultTargetPlatform: 'qq-onebot' })
assert.equal(v2Res.version, 2)
assert.equal(v2Res.users.length, 2)
assert.ok(v2Res.users.some(u => u.uid === '3546824098974101'), '16-digit UID must stay exact String')
const exportedV2 = exportUserConfig(v2Res.users)
assert.equal(exportedV2.config.length, 2)
const firstLiveOn = exportedV2.config[0].targets[0].messages.find(m => m.handler.endsWith('BilibiliLiveOnPushHandler'))
assert.equal(firstLiveOn.params.at_all, true, 'Group {atall} must become beta12 at_all: true')
assert.ok(!firstLiveOn.params.message.includes('{atall}') && !firstLiveOn.params.message.includes('{at=all}'))
assert.ok(!firstLiveOn.params.message.startsWith('\n'), 'Leading newline after {atall} must be stripped')

// 3. Verify 3.0-beta12 round-trip is 100% lossless (and optionally test external file if STARBOT_TEST_V2_FILE is set)
const v3InputJson = JSON.stringify(exportedV2.config, null, 2)
const v3Res = importUserConfig(v3InputJson)
assert.equal(v3Res.version, 3)
assert.equal(v3Res.users.length, 2)
const exportedV3 = exportUserConfig(v3Res.users)
assert.deepEqual(exportedV3.config, exportedV2.config, '3.0-beta12 round-trip must be 100% lossless')
if (process.env.STARBOT_TEST_V2_FILE) {
  const extRaw = await readFile(process.env.STARBOT_TEST_V2_FILE, 'utf8')
  const extRes = importUserConfig(extRaw, { defaultTargetPlatform: 'qq-onebot' })
  assert.ok(extRes.users && extRes.users.length > 0)
  const extExp = exportUserConfig(extRes.users)
  assert.equal(extExp.config.length, extRes.users.length)
}

// 4. Verify beta10 legacy like/share report fields are cleaned with warning
const beta10Sample = JSON.stringify([{
  uid: '22637261',
  platform: 'bilibili',
  enabled: true,
  targets: [{
    platform: 'qq-onebot',
    type: 1,
    num: '123456',
    enabled: true,
    messages: [{
      handler: 'com.starlwr.bot.bilibili.handler.BilibiliLiveOffPushHandler',
      enabled: true,
      params: {
        at_all: false,
        message: '{picture}',
        modules: {
          enableBasicInfo: true,
          enableLikeAnalysis: true,
          showLikeDetails: true,
          enableShareAnalysis: true,
          sequence: ['changeInfo', 'likeAnalysis', 'shareAnalysis', 'guardAnalysis']
        }
      }
    }]
  }]
}])
const beta10Res = importUserConfig(beta10Sample)
assert.ok(beta10Res.warnings.some(w => w.includes('likeAnalysis')))
assert.ok(!beta10Res.users[0].targets[0].live_report.modules.sequence.includes('likeAnalysis'))
assert.ok(!beta10Res.users[0].targets[0].live_report.modules.sequence.includes('shareAnalysis'))
const beta10Exp = exportUserConfig(beta10Res.users)
assert.ok(!beta10Exp.config[0].targets[0].messages[0].params.modules.enableLikeAnalysis)

// 4b. Verify legacy StarBot 3.0 event-field format upgrades cleanly to beta12 handler format
const legacyEventV3 = JSON.stringify([
  {
    uid: '3546824098974101',
    platform: 'bilibili',
    enabled: true,
    targets: [
      {
        platform: 'qq-onebot',
        type: 1,
        num: 700001234,
        enabled: true,
        messages: [
          {
            enabled: true,
            event: 'com.starlwr.bot.bilibili.event.dynamic.BilibiliDynamicUpdateEvent',
            params: {
              message: '{uname} {action}{url}{picture}',
              white_list: [],
              black_list: [],
              only_self_origin: true,
              at_all: false
            }
          },
          {
            enabled: true,
            event: 'com.starlwr.bot.bilibili.event.live.BilibiliLiveOnEvent',
            params: {
              message: '{at=all}{uname} 正在直播 {title}{url}{cover}',
              reconnect_message: '检测到下播后短时间内重新开播,本次开播不再重复通知',
              only_self_origin: false,
              at_all: true
            }
          },
          {
            enabled: true,
            event: 'com.starlwr.bot.bilibili.event.live.BilibiliLiveOffEvent',
            params: {
              message: '直播时长{time}\n{uname} 休息啦！'
            }
          }
        ]
      }
    ]
  }
])
const legacyV3Res = importUserConfig(legacyEventV3)
assert.equal(legacyV3Res.version, 3)
assert.equal(legacyV3Res.upgradedLegacyV3, true)
assert.ok(legacyV3Res.warnings.some(w => w.includes('event') && w.includes('handler')))
const legacyV3Exp = exportUserConfig(legacyV3Res.users)
const legacyMsgs = legacyV3Exp.config[0].targets[0].messages
assert.equal(legacyV3Exp.config[0].targets[0].num, '700001234')
assert.equal(legacyMsgs.length, 3)
assert.equal(legacyMsgs[0].handler, 'com.starlwr.bot.bilibili.handler.BilibiliDynamicPushHandler')
assert.equal(legacyMsgs[1].handler, 'com.starlwr.bot.bilibili.handler.BilibiliLiveOnPushHandler')
assert.equal(legacyMsgs[2].handler, 'com.starlwr.bot.bilibili.handler.BilibiliLiveOffPushHandler')
assert.ok(legacyMsgs.every(m => !('event' in m)), 'Legacy event field must be removed on export')
assert.equal(legacyMsgs[1].params.message, '{at=all}{uname} 正在直播 {title}{url}{cover}')
assert.equal(legacyMsgs[1].params.at_all, true)
assert.equal(legacyMsgs[2].params.message, '直播时长{time}\n{uname} 休息啦！')

// 5. Verify compiled app.html parses cleanly (valid JS inside all <script> tags)
const appHtml = await readFile(resolve(pluginRoot, 'src/main/resources/push-config-ui/app.html'), 'utf8')
const scripts = [...appHtml.matchAll(/<script>([\s\S]*?)<\/script>/g)].map(m => m[1])
assert.equal(scripts.length, 3, 'Expected vue, element-ui, and app inline scripts')
new vm.Script(scripts[2], { filename: 'app-bundle.js' })

// 6. Verify host push-config.js captures Bearer token from fetch(new URL('api/bootstrap', document.baseURI)) and forwards via postMessage
const hostJs = await readFile(resolve(pluginRoot, 'src/main/resources/push-config-ui/push-config.js'), 'utf8')
const postedMessages = []
const listeners = {}
const fakeFrame = {
  id: 'starbot-push-frame',
  dataset: {},
  style: {},
  setAttribute () {},
  getBoundingClientRect () { return { top: 120, height: 900 } },
  contentWindow: {
    postMessage (msg, origin) {
      postedMessages.push({ msg, origin })
    }
  }
}
const makeEl = () => ({
  id: '',
  className: '',
  hidden: false,
  dataset: {},
  style: {},
  innerHTML: '',
  textContent: '',
  classList: { toggle () {}, remove () {}, add () {} },
  setAttribute () {},
  addEventListener () {},
  querySelector () { return makeEl() },
  querySelectorAll () { return [] },
  appendChild () {},
  getBoundingClientRect () { return { top: 0, bottom: 64, height: 64 } },
  offsetWidth: 100,
  offsetLeft: 10,
  offsetTop: 0,
  offsetHeight: 36
})
const fakeTabBtn = makeEl()
const fakeLayout = makeEl()
fakeLayout.hidden = true
const fakeTabs = {
  querySelector (sel) { return sel === '[data-tab]' || sel === '[data-tab="core"]' ? { nextSibling: null } : null },
  querySelectorAll () { return [fakeTabBtn] },
  insertBefore () {},
  appendChild () {},
  addEventListener () {}
}
const fakeRoot = {
  hidden: false,
  querySelector (sel) {
    if (sel === '.starbot-layout') return { hidden: false, after () {} }
    if (sel === '.starbot-actions') return { hidden: false }
    return null
  }
}
let btnCount = 0
const sandbox = {
  URL,
  Headers: class FakeHeaders {
    constructor (init = {}) { this.map = new Map(Object.entries(init).map(([k, v]) => [k.toLowerCase(), v])) }
    get (k) { return this.map.get(k.toLowerCase()) || null }
  },
  MutationObserver: class { observe () {} },
  requestAnimationFrame: fn => { fn(); return 1 },
  window: null,
  document: {
    baseURI: 'http://127.0.0.1:7827/config/',
    readyState: 'complete',
    body: makeEl(),
    documentElement: makeEl(),
    getElementById (id) {
      if (id === 'starbot-config-center') return fakeRoot
      if (id === 'starbot-tabs') return fakeTabs
      if (id === 'starbot-tab-push-config') return null
      if (id === 'starbot-login-form') return null
      return null
    },
    createElement (tag) {
      if (tag === 'button') return btnCount++ === 0 ? fakeTabBtn : makeEl()
      if (tag === 'iframe') return fakeFrame
      if (tag === 'div') return fakeLayout.id ? makeEl() : fakeLayout
      return makeEl()
    }
  },
  setTimeout,
  clearTimeout
}
sandbox.window = {
  location: { origin: 'http://127.0.0.1:7827' },
  innerHeight: 900,
  scrollY: 0,
  scrollTo () {},
  fetch: async () => ({ ok: true, status: 200 }),
  addEventListener (type, fn) { listeners[type] = fn }
}
vm.runInNewContext(hostJs, sandbox, { filename: 'push-config.js' })
// Official app.js passes a URL object!
await sandbox.window.fetch(new URL('api/bootstrap', 'http://127.0.0.1:7827/config/'), {
  headers: { Authorization: 'Bearer SecretBeta12Pass' }
})
// Simulate iframe sending starbot-push-ready
listeners.message({
  origin: 'http://127.0.0.1:7827',
  source: fakeFrame.contentWindow,
  data: { type: 'starbot-push-ready' }
})
assert.ok(
  postedMessages.some(p => p.origin === 'http://127.0.0.1:7827' && p.msg.type === 'starbot-push-auth' && p.msg.authHeader === 'Bearer SecretBeta12Pass'),
  'Host must capture Bearer from URL fetch and deliver to same-origin iframe'
)

console.log('ALL FRONTEND & HOST VERIFICATIONS PASSED (24-UP 2.0, real beta12 3.0, beta10 cleanup, bundle syntax, URL-fetch auth handshake)')
