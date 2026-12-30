<template>
  <div class="sb-app"
       @dragenter.prevent="onPageDragEnter"
       @dragover.prevent="onPageDragOver"
       @dragleave.prevent="onPageDragLeave"
       @drop.prevent="onDropFile">
    <div v-if="pageDragging" class="sb-drop-overlay">
      <div class="sb-drop-card">
        <i class="el-icon-upload"></i>
        <p>松开鼠标，自动转换并载入 2.0 / 3.0 推送配置文件</p>
      </div>
    </div>

    <!-- Action bar (shown only when opened standalone; embedded mode uses host sticky bar) -->
    <header v-if="!embedded" class="sb-toolbar">
      <div class="sb-toolbar-status" role="status">
        <span class="sb-status-dot" :data-state="statusState"></span>
        <span class="sb-status-text">{{ statusText }}</span>
      </div>
      <div class="sb-toolbar-actions">
        <button type="button" class="sb-btn" :disabled="busy" @click="loadRemote()">读取配置</button>
        <button type="button" class="sb-btn" :disabled="busy" @click="openRawJson">编辑 JSON</button>
        <button type="button" class="sb-btn" :disabled="busy || !loaded || needsReload" @click="validateConfiguration">校验配置</button>
        <button type="button" class="sb-btn" :disabled="busy || !loaded || needsReload" @click="saveDraft">保存草稿</button>
        <button v-if="dirty || (remote && remote.hasDraft)" type="button" class="sb-btn sb-delete" :disabled="busy || !loaded" @click="discardDraft">放弃草稿</button>
        <button type="button" class="sb-btn sb-primary" :disabled="busy || !loaded || needsReload" @click="applyConfiguration">保存并应用</button>
      </div>
    </header>

    <div ref="scroll" :class="embedded ? 'sb-flow' : 'sb-scroll'">
    <!-- Overview -->
    <section class="sb-surface sb-overview">
      <div class="sb-overview-head">
        <div class="sb-overview-title">
          <h3>全部主播</h3>
          <span class="sb-muted">{{ liveCheckedText }}</span>
        </div>
        <button type="button" class="sb-btn sb-small" :disabled="liveLoading || !summary.biliUids.length" @click="refreshLiveStatus(true)">
          <i :class="liveLoading ? 'el-icon-loading' : 'el-icon-refresh'"></i>{{ liveLoading ? '刷新中' : '刷新直播状态' }}
        </button>
      </div>
      <div class="sb-stat-grid">
        <button type="button" class="sb-stat" :aria-pressed="String(activeFilter === 'all')" @click="applyFilter('all')">
          <span class="sb-stat-value">{{ summary.total }}</span>
          <span class="sb-stat-label">在册主播（含停用）</span>
        </button>
        <button type="button" class="sb-stat sb-stat-live" :aria-pressed="String(activeFilter === 'live')" @click="applyFilter('live')">
          <span class="sb-stat-value">{{ summary.live }}<i v-if="summary.live > 0" class="sb-live-pulse" aria-hidden="true"></i></span>
          <span class="sb-stat-label">正在直播</span>
          <span class="sb-stat-sub" :title="summary.liveNames.join('、')">{{ summary.liveNames.length ? summary.liveNames.join('、') : '当前没有主播在直播' }}</span>
        </button>
        <button type="button" class="sb-stat sb-stat-good" :aria-pressed="String(activeFilter === 'enabled')" @click="applyFilter('enabled')">
          <span class="sb-stat-value">{{ summary.enabled }}</span>
          <span class="sb-stat-label">已启用主播</span>
          <span class="sb-stat-sub">已停用 {{ summary.disabled }} 位</span>
        </button>
      </div>
      <p class="sb-help">
        在册人数包含停用主播；正在直播仅统计已启用的 B 站主播，优先读取 StarBot 直播间连接状态，未连接时回退查询 B 站接口，每 60 秒自动刷新。点击卡片可筛选下方主播。
      </p>
    </section>

    <!-- 2.0 auto conversion: single entry, switches + drag & drop -->
    <section class="sb-surface sb-v2">
      <div class="sb-v2-head">
        <div>
          <h3>2.0 配置自动转换</h3>
          <p class="sb-section-description">把 StarBot 2.0 的「推送配置.json」放到 StarBot 根目录或 data 目录即可自动转换为 3.0-beta13 格式写入 {{ datasourceDisplayPath }}，由 StarBot 自动加载。</p>
        </div>
        <button type="button" class="sb-btn sb-small" :disabled="busy || !loaded" @click="scanV2Now"><i class="el-icon-search"></i>立即检测</button>
      </div>
      <div class="sb-v2-grid">
        <div class="sb-switch-row" :class="{ 'is-on': v2Settings.enabled }">
          <span>自动检测转换 <code>推送配置.json</code><small>支持根目录或 data 目录；转换写入 {{ datasourceDisplayPath }} 后自动删除 2.0 原文件，不生成备份</small></span>
          <SbSwitch v-model="v2Settings.enabled" :disabled="busy || !loaded" title="自动检测转换 推送配置.json" @change="saveV2Settings"/>
        </div>
        <div class="sb-switch-row" :class="{ 'is-on': v2Settings.autoConvertDatasource }">
          <span>同时检测旧版 <code>{{ datasourceDisplayPath }}</code><small>2.0 或旧版 3.0（event 字段）配置保存为 {{ datasourceDisplayPath }} 时原地升级</small></span>
          <SbSwitch v-model="v2Settings.autoConvertDatasource" :disabled="busy || !loaded" title="同时检测旧版 datasource.json" @change="saveV2Settings"/>
        </div>
      </div>
      <div class="sb-dropzone" :class="{ 'is-dragover': zoneDragging }"
           role="button" tabindex="0"
           @click="triggerDropInput"
           @keydown.enter.prevent="triggerDropInput"
           @dragenter.stop.prevent="zoneDragging = true"
           @dragover.stop.prevent="zoneDragging = true"
           @dragleave.stop.prevent="zoneDragging = false"
           @drop.stop.prevent="onDropFile">
        <i class="el-icon-upload2"></i>
        <span>将 StarBot 2.0「推送配置.json」或旧版 / 新版 3.0「datasource.json」<strong>拖拽到此处</strong>自动转换并载入，或点击选择文件</span>
        <input ref="dropFileInput" type="file" accept=".json" style="display: none;" @change="onDropInputChange">
      </div>
      <div v-for="item in pendingFiles" :key="item.key" class="sb-notice sb-pending">
        <div>
          <strong>多机器人 2.0 文件「{{ item.filename }}」等待映射</strong>
          <div>缺少发送平台映射的机器人：{{ (item.missingBots || []).join('、') }}</div>
        </div>
        <div class="sb-pending-actions">
          <button type="button" class="sb-btn sb-small sb-primary" :disabled="busy" @click="openPendingMapping(item)">填写映射并转换</button>
          <button type="button" class="sb-btn sb-small sb-delete" :disabled="busy" @click="discardPending(item)">忽略并删除</button>
        </div>
      </div>
    </section>

    <ConfigJson
      ref="editor"
      class="sb-editor-section"
      :report-preview-renderer="previewReport"
      :sender-platforms="senderPlatforms"
      :default-platform-hint="defaultPlatformHint"
      :live-uids="liveUids"
      :event-to-handler-map="eventToHandlerMap"
      @modify="markModified"
      @imported="onEditorImported"
      @summary="onSummary"
      @filter-change="activeFilter = $event"
    />
    </div>

    <el-dialog title="编辑完整 JSON" custom-class="roundDialog" :visible.sync="rawVisible" width="75%">
      <p class="sb-dialog-note">可编辑自定义处理器和全部参数。点击“载入编辑器”后，需再点击“保存并应用”才会写入 {{ datasourceDisplayPath }}。</p>
      <el-input type="textarea" :rows="18" spellcheck="false" v-model="rawJson"/>
      <span slot="footer">
        <el-button plain @click="rawVisible = false">取消</el-button>
        <el-button type="primary" plain @click="importRawJson">载入编辑器</el-button>
      </span>
    </el-dialog>

    <el-dialog title="多机器人 2.0 文件平台映射" custom-class="roundDialog" :visible.sync="pendingMappingVisible">
      <p class="sb-dialog-note">
        文件 <strong>{{ activePending ? activePending.filename : '' }}</strong> 包含多个 2.0 机器人，请填写各机器人对应的 3.0 发送平台名称（转换写入 {{ datasourceDisplayPath }} 后自动删除原 2.0 文件）。
      </p>
      <el-form label-width="140px" @submit.native.prevent>
        <el-form-item v-for="row in pendingMappingRows" :key="row.qq" :label="'机器人 ' + row.qq">
          <el-input v-model="row.platform" placeholder="发送平台名称（如 qq-onebot）" @keyup.enter.native="submitPendingMapping"/>
        </el-form-item>
      </el-form>
      <span slot="footer">
        <el-button plain @click="pendingMappingVisible = false">取消</el-button>
        <el-button type="primary" plain :disabled="busy" @click="submitPendingMapping">确认转换</el-button>
      </span>
    </el-dialog>
  </div>
</template>

<script>
import ConfigJson from './ConfigJson'
import SbSwitch from './SbSwitch'

const LIVE_REFRESH_MS = 60000

export default {
  name: 'ConfigJsonPluginApp',
  components: { ConfigJson, SbSwitch },
  data () {
    return {
      busy: false,
      loaded: false,
      hydrating: false,
      dirty: false,
      needsReload: false,
      remote: null,
      senderPlatforms: [],
      eventToHandlerMap: {},
      defaultPlatformHint: 'qq-onebot',
      v2Settings: { enabled: true, autoConvertDatasource: true },
      pendingFiles: [],
      rawVisible: false,
      rawJson: '',
      pendingMappingVisible: false,
      activePending: null,
      pendingMappingRows: [],
      zoneDragging: false,
      pageDragging: false,
      dragCounter: 0,
      authReady: false,
      embedded: false,
      hostActive: true,
      summary: { total: 0, enabled: 0, disabled: 0, live: 0, liveNames: [], targets: 0, enabledTargets: 0, rules: 0, biliUids: [] },
      activeFilter: 'all',
      liveUids: [],
      liveLoading: false,
      liveCheckedAt: null,
      liveError: '',
      lastLiveKey: ''
    }
  },
  computed: {
    datasourceDisplayPath () {
      const raw = this.remote && this.remote.datasourcePath ? String(this.remote.datasourcePath).replace(/\\/g, '/') : ''
      if (!raw) return 'data/datasource.json'
      const parts = raw.split('/').filter(Boolean)
      if (parts.length >= 2 && parts[parts.length - 2].toLowerCase() === 'data') {
        return 'data/' + parts[parts.length - 1]
      }
      return parts[parts.length - 1] || 'data/datasource.json'
    },
    statusState () {
      if (!this.loaded) return 'pending'
      if (this.needsReload) return 'error'
      if (this.dirty || (this.remote && this.remote.hasDraft)) return 'warn'
      return 'ok'
    },
    statusText () {
      if (!this.loaded) return '正在连接 StarBot 配置管理接口…'
      if (this.needsReload) return '正式配置已在外部变化，请点击“读取配置”刷新后再保存'
      if (this.dirty) return '有未保存的修改 · 点击“保存并应用”写入 ' + this.datasourceDisplayPath
      if (this.remote && this.remote.hasDraft) return '正在编辑服务器草稿 · 尚未应用到机器人'
      return '已与 ' + this.datasourceDisplayPath + ' 同步 · StarBot 会自动热重载'
    },
    liveCheckedText () {
      if (this.liveError) return '直播状态获取失败：' + this.liveError
      if (!this.liveCheckedAt) return this.summary.biliUids.length ? '正在获取直播状态…' : '暂无可统计的 B 站主播'
      const d = new Date(this.liveCheckedAt)
      const pad = n => String(n).padStart(2, '0')
      return '实时状态 · 更新于 ' + pad(d.getHours()) + ':' + pad(d.getMinutes()) + ':' + pad(d.getSeconds())
    },
    toolbarPayload () {
      return {
        type: 'starbot-push-toolbar',
        state: this.statusState,
        text: this.statusText,
        busy: this.busy,
        loaded: this.loaded,
        needsReload: this.needsReload,
        canDiscard: Boolean(this.dirty || (this.remote && this.remote.hasDraft))
      }
    }
  },
  watch: {
    toolbarPayload: {
      deep: true,
      handler () { this.notifyHostToolbar() }
    },
    rawVisible (v) { if (v) this.requestHostViewport() },
    pendingMappingVisible (v) { if (v) this.requestHostViewport() }
  },
  mounted () {
    window.addEventListener('message', this.onHostMessage)
    if (window.parent && window.parent !== window) {
      this.enableEmbeddedMode()
      window.parent.postMessage({ type: 'starbot-push-ready' }, window.location.origin)
      this._authFallbackTimer = setTimeout(() => {
        if (!this.authReady) this.bootstrap()
      }, 600)
    } else {
      this.bootstrap()
    }
    this._liveTimer = setInterval(() => {
      if (this.hostActive && this.loaded) this.refreshLiveStatus(false)
    }, LIVE_REFRESH_MS)
  },
  beforeDestroy () {
    window.removeEventListener('message', this.onHostMessage)
    if (this._authFallbackTimer) clearTimeout(this._authFallbackTimer)
    if (this._liveTimer) clearInterval(this._liveTimer)
    if (this._liveDebounce) clearTimeout(this._liveDebounce)
    if (this._resizeObserver) this._resizeObserver.disconnect()
    if (this._mutationObserver) this._mutationObserver.disconnect()
    if (this._modalObserver) this._modalObserver.disconnect()
    if (this._wheelGuard) document.removeEventListener('wheel', this._wheelGuard)
    if (this._modalRaf) cancelAnimationFrame(this._modalRaf)
    if (this._heightRaf) cancelAnimationFrame(this._heightRaf)
  },
  methods: {
    enableEmbeddedMode () {
      if (this.embedded) return
      this.embedded = true
      document.documentElement.classList.add('is-embedded')
      document.body.classList.add('is-embedded')
      this.notifyHostToolbar()
      this.$nextTick(() => {
        this.reportHeight()
        if (typeof ResizeObserver !== 'undefined') {
          this._resizeObserver = new ResizeObserver(() => this.scheduleReportHeight())
          this._resizeObserver.observe(this.$el)
        }
        if (typeof MutationObserver !== 'undefined') {
          this._mutationObserver = new MutationObserver(() => this.scheduleReportHeight())
          this._mutationObserver.observe(this.$el, { childList: true, subtree: true, attributes: true, attributeFilter: ['style', 'class'] })
          // Dialogs / message boxes are appended to <body>: watch them to lock the host page scroll
          this._modalObserver = new MutationObserver(() => this.scheduleModalCheck())
          this._modalObserver.observe(document.body, { childList: true, subtree: true, attributes: true, attributeFilter: ['style', 'class'] })
        }
        this.installWheelGuard()
      })
    },
    scheduleModalCheck () {
      if (this._modalRaf) return
      this._modalRaf = requestAnimationFrame(() => {
        this._modalRaf = 0
        this.checkModalState()
      })
    },
    checkModalState () {
      const wrappers = document.querySelectorAll('.el-dialog__wrapper, .el-message-box__wrapper')
      let open = false
      for (const el of wrappers) {
        if (el.style.display !== 'none' && getComputedStyle(el).display !== 'none') {
          open = true
          break
        }
      }
      if (open !== this._modalOpen) {
        this._modalOpen = open
        if (window.parent && window.parent !== window) {
          window.parent.postMessage({ type: 'starbot-push-modal', open }, window.location.origin)
        }
      }
    },
    // While a dialog is open, never let wheel scrolling leak out of the scrollable area under the pointer
    // (dialog body, dropdown list, textarea...). Without this the page behind the dialog would move.
    installWheelGuard () {
      if (this._wheelGuard) return
      const scrollableY = el => {
        if (!(el instanceof Element)) return false
        const style = getComputedStyle(el)
        return /(auto|scroll)/.test(style.overflowY) && el.scrollHeight > el.clientHeight + 1
      }
      this._wheelGuard = event => {
        if (!this._modalOpen || event.ctrlKey) return
        let el = event.target
        while (el && el !== document.body && el !== document.documentElement) {
          if (scrollableY(el)) {
            const atTop = el.scrollTop <= 0
            const atBottom = el.scrollTop + el.clientHeight >= el.scrollHeight - 1
            if ((event.deltaY < 0 && !atTop) || (event.deltaY > 0 && !atBottom)) return
          }
          el = el.parentElement
        }
        event.preventDefault()
      }
      document.addEventListener('wheel', this._wheelGuard, { passive: false })
    },
    scheduleReportHeight () {
      if (!this.embedded || this._heightRaf) return
      this._heightRaf = requestAnimationFrame(() => {
        this._heightRaf = 0
        this.reportHeight()
      })
    },
    reportHeight () {
      if (!this.embedded || !window.parent || window.parent === window || !this.$el) return
      const rect = this.$el.getBoundingClientRect()
      const h = Math.max(480, Math.ceil(Math.max(this.$el.scrollHeight, rect.height) + 12))
      if (h !== this._lastReportedHeight) {
        this._lastReportedHeight = h
        window.parent.postMessage({ type: 'starbot-push-height', height: h }, window.location.origin)
      }
    },
    notifyHostToolbar () {
      if (this.embedded && window.parent && window.parent !== window) {
        window.parent.postMessage(this.toolbarPayload, window.location.origin)
      }
    },
    requestHostViewport () {
      if (this.embedded && window.parent && window.parent !== window) {
        window.parent.postMessage({ type: 'starbot-push-request-viewport' }, window.location.origin)
      }
    },
    onHostMessage (event) {
      if (event.origin !== window.location.origin) return
      const msg = event.data
      if (!msg || typeof msg !== 'object') return
      if (msg.type === 'starbot-push-embedded') {
        this.enableEmbeddedMode()
      } else if (msg.type === 'starbot-push-modal-mode') {
        const root = document.documentElement
        if (msg.on) {
          root.style.setProperty('--sb-vp-top', '0px')
          root.style.setProperty('--sb-vp-height', Math.max(240, Number(msg.height) || window.innerHeight) + 'px')
          const offset = Math.max(0, Number(msg.offset) || 0)
          root.scrollTop = offset
          document.body.scrollTop = offset
        } else {
          root.scrollTop = 0
          document.body.scrollTop = 0
        }
      } else if (msg.type === 'starbot-push-viewport') {
        const root = document.documentElement.style
        root.setProperty('--sb-vp-top', Math.max(0, Number(msg.top) || 0) + 'px')
        root.setProperty('--sb-vp-height', Math.max(280, Number(msg.height) || window.innerHeight) + 'px')
      } else if (msg.type === 'starbot-push-action') {
        if (msg.action === 'reload') this.loadRemote()
        else if (msg.action === 'raw') this.openRawJson()
        else if (msg.action === 'validate') this.validateConfiguration()
        else if (msg.action === 'draft') this.saveDraft()
        else if (msg.action === 'discard') this.discardDraft()
        else if (msg.action === 'apply') this.applyConfiguration()
      } else if (msg.type === 'starbot-push-auth') {
        if (typeof window.__setPushAuthHeader === 'function') window.__setPushAuthHeader(msg.authHeader || '')
        const firstReady = !this.authReady
        this.authReady = true
        if (this._authFallbackTimer) {
          clearTimeout(this._authFallbackTimer)
          this._authFallbackTimer = null
        }
        if (firstReady || !this.loaded) this.bootstrap()
      } else if (msg.type === 'starbot-push-activated') {
        this.hostActive = true
        this.notifyHostToolbar()
        this.scheduleReportHeight()
        if (!this.loaded && !this.busy) this.bootstrap()
        else this.refreshLiveStatus(false)
      } else if (msg.type === 'starbot-push-deactivated') {
        this.hostActive = false
      }
    },
    notifyHostBadge () {
      if (window.parent && window.parent !== window) {
        const errorCount = (this.remote && this.remote.validation && this.remote.validation.errors)
          ? this.remote.validation.errors.length : 0
        window.parent.postMessage({
          type: 'starbot-push-badge',
          dirty: this.dirty,
          hasDraft: Boolean(this.remote && this.remote.hasDraft),
          pendingCount: this.pendingFiles.length,
          liveCount: this.summary.live,
          errorCount
        }, window.location.origin)
      }
    },
    getClient () {
      return window.__pushPluginClient
    },
    async bootstrap () {
      if (this.busy) return
      try {
        const meta = await this.getClient().metadata()
        if (meta) {
          this.senderPlatforms = Array.isArray(meta.senderPlatforms) ? meta.senderPlatforms : []
          if (meta.defaultTargetPlatform) this.defaultPlatformHint = meta.defaultTargetPlatform
          if (Array.isArray(meta.registeredHandlers)) {
            const counts = {}
            const map = {}
            meta.registeredHandlers.forEach(item => {
              if (item && item.eventType && item.className) {
                counts[item.eventType] = (counts[item.eventType] || 0) + 1
                map[item.eventType] = item.className
              }
            })
            const uniqueMap = {}
            Object.keys(map).forEach(ev => {
              if (counts[ev] === 1) uniqueMap[ev] = map[ev]
            })
            this.eventToHandlerMap = uniqueMap
          }
        }
      } catch (_) {}
      await this.loadRemote(true)
      this.refreshLiveStatus(true)
    },
    onSummary (summary) {
      this.summary = summary
      const key = (summary.biliUids || []).slice().sort().join(',')
      if (key !== this.lastLiveKey && this.loaded) {
        if (this._liveDebounce) clearTimeout(this._liveDebounce)
        this._liveDebounce = setTimeout(() => this.refreshLiveStatus(false), 800)
      }
      this.notifyHostBadge()
    },
    async refreshLiveStatus (manual) {
      const uids = this.summary.biliUids || []
      const key = uids.slice().sort().join(',')
      if (!uids.length) {
        this.liveUids = []
        this.lastLiveKey = key
        return
      }
      if (this.liveLoading) return
      this.liveLoading = true
      try {
        const resp = await this.getClient().liveStatus(uids)
        this.liveUids = Array.isArray(resp.liveUids) ? resp.liveUids.map(String) : []
        this.liveCheckedAt = resp.checkedAt || new Date().toISOString()
        this.liveError = ''
        this.lastLiveKey = key
        if (manual === true && this.loaded) {
          this.$message.success({ message: '直播状态已刷新：' + this.liveUids.length + ' 位主播正在直播' })
        }
      } catch (err) {
        this.liveError = (err && err.message) || '未知错误'
      } finally {
        this.liveLoading = false
      }
    },
    applyFilter (mode) {
      this.activeFilter = mode
      if (this.$refs.editor) this.$refs.editor.setFilter(mode)
      const target = this.$refs.editor && this.$refs.editor.$el
      if (this.embedded && target && window.parent && window.parent !== window) {
        window.parent.postMessage({ type: 'starbot-push-scroll-to', offset: target.offsetTop }, window.location.origin)
      } else if (target && target.scrollIntoView) {
        target.scrollIntoView({ behavior: 'smooth', block: 'start' })
      }
    },
    previewReport (modules, signal, context) {
      return this.getClient().previewReport(modules, signal, context)
    },
    markModified () {
      if (!this.hydrating) {
        this.dirty = true
        this.notifyHostBadge()
      }
    },
    onEditorImported () {
      this.dirty = true
      this.notifyHostBadge()
    },
    showError (err) {
      if (err && err.status === 409) this.needsReload = true
      this.$message.error({ message: (err && err.message) || '操作失败', duration: 9000, showClose: true })
    },
    syncV2Status (v2Status) {
      if (!v2Status) return
      this.v2Settings.enabled = Boolean(v2Status.enabled)
      this.v2Settings.autoConvertDatasource = Boolean(v2Status.autoConvertDatasource)
      this.pendingFiles = Array.isArray(v2Status.pendingFiles) ? v2Status.pendingFiles : []
      this.notifyHostBadge()
    },
    async hydrate (state) {
      const rawText = state.hasDraft
        ? (typeof state.draftRaw === 'string' ? state.draftRaw : JSON.stringify(state.draftUsers || []))
        : (typeof state.liveRaw === 'string' && state.liveFormat === 'V3' ? state.liveRaw : JSON.stringify(state.users || []))
      this.hydrating = true
      let upgradedLegacyV3 = false
      try {
        const res = this.$refs.editor.onImportJson(rawText, { silent: true })
        if (!res.ok) throw new Error((res.error && res.error.message) || '服务器配置无法载入编辑器')
        upgradedLegacyV3 = Boolean(res.upgradedLegacyV3)
        await this.$nextTick()
        this.remote = state
        this.loaded = true
        this.dirty = upgradedLegacyV3
        this.needsReload = Boolean(state.draftStale)
        if (state.v2Status) this.syncV2Status(state.v2Status)
        this.notifyHostBadge()
      } finally {
        this.hydrating = false
      }
      if (upgradedLegacyV3) {
        this.$message.warning({
          message: '当前 ' + this.datasourceDisplayPath + ' 仍使用旧版 3.0 的 event 字段，已自动升级为 beta13 handler 格式，点击顶部“保存并应用”即可写回生效',
          duration: 12000,
          showClose: true
        })
      }
    },
    async loadRemote (silent = false) {
      if (this.busy) return false
      if (!silent && this.dirty) {
        try {
          await this.$confirm('读取配置会覆盖尚未保存的页面修改，是否继续？', '读取配置', { type: 'warning', roundButton: true })
        } catch (_) {
          return false
        }
      }
      this.busy = true
      try {
        const state = await this.getClient().state()
        await this.hydrate(state)
        if (!silent) this.$message.success({ message: '已读取最新配置~' })
        return true
      } catch (err) {
        this.showError(err)
        return false
      } finally {
        this.busy = false
      }
    },
    currentUsers () {
      const users = this.$refs.editor.getExportObject()
      if (users == null) throw new Error('当前配置无效，请先修正页面内容')
      return users
    },
    async saveDraft () {
      if (this.busy || !this.loaded) return
      this.busy = true
      try {
        const users = this.currentUsers()
        await this.getClient().stage(users, this.remote ? this.remote.revision : null)
        this.remote = await this.getClient().state()
        this.dirty = false
        this.needsReload = false
        this.notifyHostBadge()
        this.$message.success({ message: '草稿已保存，尚未应用到机器人' })
      } catch (err) {
        this.showError(err)
      } finally {
        this.busy = false
      }
    },
    async validateConfiguration () {
      if (this.busy || !this.loaded) return
      this.busy = true
      try {
        const result = await this.getClient().validate(this.currentUsers())
        if (!result.valid) throw new Error((result.errors || []).join('；') || '配置校验失败')
        const warnText = result.warnings && result.warnings.length ? ('（提示：' + result.warnings.join('；') + '）') : ''
        this.$message.success({ message: '配置校验通过，正式配置未改动' + warnText })
      } catch (err) {
        this.showError(err)
      } finally {
        this.busy = false
      }
    },
    async applyConfiguration () {
      if (this.busy || !this.loaded) return
      this.busy = true
      try {
        const result = await this.getClient().apply(this.currentUsers(), this.remote ? this.remote.revision : null)
        if (result && result.state) {
          this.remote = result.state
          if (result.state.v2Status) this.syncV2Status(result.state.v2Status)
        }
        this.dirty = false
        this.needsReload = false
        this.notifyHostBadge()
        this.$message.success({ message: '已保存并应用到 ' + this.datasourceDisplayPath + '，StarBot 将自动热重载' })
      } catch (err) {
        this.showError(err)
      } finally {
        this.busy = false
      }
    },
    async discardDraft () {
      if (this.busy || !this.loaded) return
      try {
        await this.$confirm('放弃草稿与页面修改，重新读取正式配置，是否继续？', '放弃草稿', { type: 'warning', roundButton: true })
      } catch (_) {
        return
      }
      this.busy = true
      try {
        await this.hydrate(await this.getClient().revert())
        this.$message.success({ message: '已放弃草稿并恢复正式配置' })
      } catch (err) {
        this.showError(err)
      } finally {
        this.busy = false
      }
    },
    openRawJson () {
      const json = this.$refs.editor.getConfigJson()
      if (json == null) return
      this.rawJson = json
      this.rawVisible = true
    },
    importRawJson () {
      const res = this.$refs.editor.onImportJson(this.rawJson, { silent: false })
      if (res.ok) {
        this.rawVisible = false
        this.markModified()
      }
    },
    async saveV2Settings () {
      if (this.busy || !this.loaded) return
      this.busy = true
      try {
        const resp = await this.getClient().updateV2Settings({
          enabled: this.v2Settings.enabled,
          autoConvertDatasource: this.v2Settings.autoConvertDatasource
        })
        if (resp && resp.status) this.syncV2Status(resp.status)
        const summary = resp && resp.summary
        if (summary && (summary.convertedCount > 0 || summary.datasourceConverted)) {
          if (resp.state) await this.hydrate(resp.state)
          if (summary.errorCount > 0) {
            this.$message.warning({ message: (summary.messages || []).join('；'), duration: 12000, showClose: true })
          } else {
            this.$message.success({ message: (summary.messages || []).join('；') || '设置已保存并已完成转换' })
          }
        } else if (summary && summary.errorCount > 0) {
          this.$message.error({ message: (summary.messages || []).join('；') || '转换检测失败', duration: 12000, showClose: true })
        } else {
          this.$message.success({ message: '2.0 自动转换设置已更新' })
        }
      } catch (err) {
        this.showError(err)
        this.busy = false
        await this.loadRemote(true)
      } finally {
        this.busy = false
      }
    },
    async scanV2Now () {
      if (this.busy || !this.loaded) return
      this.busy = true
      try {
        const resp = await this.getClient().scanV2()
        if (resp && resp.status) this.syncV2Status(resp.status)
        const summary = resp && resp.summary
        if (summary && (summary.convertedCount > 0 || summary.datasourceConverted)) {
          if (resp.state) await this.hydrate(resp.state)
          if (summary.errorCount > 0) {
            this.$message.warning({ message: (summary.messages || []).join('；'), duration: 12000, showClose: true })
          } else {
            this.$message.success({ message: (summary.messages || []).join('；') || '已完成转换并刷新配置' })
          }
        } else if (summary && summary.errorCount > 0) {
          this.$message.error({ message: (summary.messages || []).join('；') || '检测转换失败', duration: 12000, showClose: true })
        } else if (summary && summary.pendingCount > 0) {
          this.$message.warning({ message: (summary.messages || []).join('；') || '检测到多机器人 2.0 文件，请填写平台映射' })
        } else {
          this.$message.info({ message: '未在根目录或 data 目录检测到待转换的 2.0「推送配置.json」' })
        }
      } catch (err) {
        this.showError(err)
      } finally {
        this.busy = false
      }
    },
    openPendingMapping (item) {
      this.activePending = item
      this.pendingMappingRows = (item.missingBots || []).map((qq, idx) => ({
        qq: String(qq),
        platform: idx === 0 ? this.defaultPlatformHint : ''
      }))
      this.pendingMappingVisible = true
    },
    async submitPendingMapping () {
      if (!this.activePending) return
      const map = {}
      for (const row of this.pendingMappingRows) {
        if (!row.platform || !row.platform.trim()) {
          this.$message.error({ message: '请填写机器人 ' + row.qq + ' 的发送平台名称' })
          return
        }
        map[row.qq] = row.platform.trim()
      }
      this.busy = true
      try {
        const resp = await this.getClient().convertPendingV2(this.activePending.key, map)
        this.pendingMappingVisible = false
        if (resp && resp.status) this.syncV2Status(resp.status)
        if (resp && resp.state) await this.hydrate(resp.state)
        this.$message.success({ message: (resp && resp.messages && resp.messages.join('；')) || '已转换并删除 2.0 文件' })
      } catch (err) {
        this.showError(err)
      } finally {
        this.busy = false
      }
    },
    async discardPending (item) {
      try {
        await this.$confirm('确认忽略并删除待处理的 2.0 文件「' + item.filename + '」？', '提示', { type: 'warning', roundButton: true })
      } catch (_) {
        return
      }
      this.busy = true
      try {
        this.syncV2Status(await this.getClient().discardPendingV2(item.key))
        this.$message.success({ message: '已处理' })
      } catch (err) {
        this.showError(err)
      } finally {
        this.busy = false
      }
    },
    triggerDropInput () {
      if (this.$refs.dropFileInput) this.$refs.dropFileInput.click()
    },
    onDropInputChange (e) {
      const file = e.target.files && e.target.files[0]
      if (e.target) e.target.value = ''
      if (file) this.processDroppedFile(file)
    },
    onPageDragEnter (e) {
      if (e.dataTransfer && Array.from(e.dataTransfer.types || []).includes('Files')) {
        this.dragCounter++
        this.pageDragging = true
      }
    },
    onPageDragOver (e) {
      if (e.dataTransfer) e.dataTransfer.dropEffect = 'copy'
    },
    onPageDragLeave () {
      this.dragCounter = Math.max(0, this.dragCounter - 1)
      if (this.dragCounter === 0) this.pageDragging = false
    },
    onDropFile (e) {
      this.dragCounter = 0
      this.pageDragging = false
      this.zoneDragging = false
      const files = e.dataTransfer && e.dataTransfer.files
      if (files && files.length) this.processDroppedFile(files[0])
    },
    async processDroppedFile (file) {
      if (this.dirty) {
        try {
          await this.$confirm('当前页面有未保存修改，载入「' + file.name + '」会覆盖当前内容，是否继续？', '自动转换并载入', {
            confirmButtonText: '确定', cancelButtonText: '取消', type: 'warning', roundButton: true
          })
        } catch (_) {
          return
        }
      }
      const reader = new FileReader()
      reader.onload = event => {
        const text = String(event.target.result || '').trim()
        const res = this.$refs.editor.onImportJson(text, { silent: false, sourceFilename: file.name })
        if (res.ok) this.markModified()
      }
      reader.onerror = () => this.$message.error({ message: '读取拖入文件失败' })
      reader.readAsText(file)
    }
  }
}
</script>

<style>
html:not(.is-embedded), body:not(.is-embedded) { height: 100%; overflow: hidden; }
html.is-embedded, body.is-embedded { height: auto; overflow: hidden; }

.sb-app {
  position: relative;
  height: 100vh;
  display: flex;
  flex-direction: column;
}
body.is-embedded .sb-app {
  height: auto;
  display: block;
}

.sb-flow {
  padding: 2px 2px 16px;
}

/* Scroll area below the fixed toolbar: content never slides behind the toolbar's rounded corners */
.sb-scroll {
  flex: 1 1 auto;
  min-height: 0;
  overflow-y: auto;
  overscroll-behavior: contain;
  padding: 0 4px 28px;
  scrollbar-width: thin;
  scrollbar-color: #e4d8c2 transparent;
}
.sb-scroll::-webkit-scrollbar { width: 8px; }
.sb-scroll::-webkit-scrollbar-thumb { background: #e4d8c2; border-radius: 8px; }
.sb-scroll::-webkit-scrollbar-track { background: transparent; }

/* ---------- Toolbar ---------- */
.sb-toolbar {
  flex: none;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 14px;
  flex-wrap: wrap;
  padding: 12px 16px;
  margin: 0 4px 16px;
  border: 1px solid var(--sb-border);
  border-radius: 16px;
  background: #fffdf8;
  box-shadow: 0 4px 16px #70552a08;
}
.sb-toolbar-status { display: flex; align-items: center; gap: 9px; min-width: 0; font-size: 13px; color: #6c7686; }
.sb-status-text { overflow-wrap: anywhere; }
.sb-status-dot { width: 9px; height: 9px; flex-shrink: 0; border-radius: 50%; background: #c7ccd4; }
.sb-status-dot[data-state="ok"] { background: var(--sb-good); box-shadow: 0 0 0 4px #3293741f; }
.sb-status-dot[data-state="warn"] { background: #e3a43c; box-shadow: 0 0 0 4px #e3a43c24; }
.sb-status-dot[data-state="error"] { background: var(--sb-danger); box-shadow: 0 0 0 4px #d34d6420; }
.sb-status-dot[data-state="pending"] { animation: sb-pulse 1.6s ease-out infinite; }
.sb-toolbar-actions { display: flex; align-items: center; gap: 8px; flex-wrap: wrap; justify-content: flex-end; }

/* ---------- Overview ---------- */
.sb-overview-head { display: flex; align-items: center; justify-content: space-between; gap: 12px; flex-wrap: wrap; margin-bottom: 14px; }
.sb-overview-title { display: flex; align-items: baseline; gap: 10px; flex-wrap: wrap; }
.sb-stat-grid { display: grid; grid-template-columns: repeat(3, minmax(0, 1fr)); gap: 12px; }
.sb-stat {
  position: relative;
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  gap: 2px;
  min-width: 0;
  padding: 14px 16px 13px;
  border: 1px solid #ebe6db;
  border-radius: 14px;
  background: #fff;
  text-align: left;
  cursor: pointer;
  transition: border-color .2s, box-shadow .2s, background .2s, transform .2s;
}
.sb-stat:hover { border-color: #e6c792; box-shadow: 0 6px 18px #c08b2614; }
.sb-stat[aria-pressed="true"] { border-color: #ecc77f; background: #fffaf0; box-shadow: 0 0 0 1px #f3dfb6; }
.sb-stat-static { cursor: default; }
.sb-stat-static:hover { border-color: #ebe6db; box-shadow: none; }
.sb-stat-value {
  display: inline-flex; align-items: center; gap: 8px;
  font-size: 30px; font-weight: 650; line-height: 1.15; color: var(--sb-heading);
  font-variant-numeric: tabular-nums; letter-spacing: .5px;
}
.sb-stat-value small { font-size: 15px; font-weight: 500; color: var(--sb-faint); }
.sb-stat-label { font-size: 13px; color: #6c7686; font-weight: 500; }
.sb-stat-sub { max-width: 100%; font-size: 12px; color: var(--sb-faint); overflow: hidden; white-space: nowrap; text-overflow: ellipsis; }
.sb-stat-live .sb-stat-value { color: var(--sb-live); }
.sb-stat-good .sb-stat-value { color: var(--sb-good); }
.sb-live-pulse { width: 9px; height: 9px; border-radius: 50%; background: var(--sb-live); animation: sb-pulse 1.6s ease-out infinite; }

/* ---------- 2.0 auto conversion ---------- */
.sb-v2-head { display: flex; align-items: flex-start; justify-content: space-between; gap: 14px; flex-wrap: wrap; margin-bottom: 14px; }
.sb-v2-grid { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 12px; }
.sb-dropzone {
  display: flex; align-items: center; justify-content: center; gap: 8px;
  margin-top: 12px; padding: 14px 16px;
  border: 1px dashed #e2cfa5; border-radius: 12px; background: #fffdf8;
  color: #a07538; font-size: 13px; text-align: center; cursor: pointer;
  transition: background .18s, border-color .18s;
}
.sb-dropzone:hover, .sb-dropzone.is-dragover { background: #fff4d9; border-color: #e0b766; }
.sb-dropzone i { font-size: 18px; }
.sb-pending { display: flex; align-items: center; justify-content: space-between; gap: 12px; flex-wrap: wrap; margin-top: 12px; }
.sb-pending strong { color: #946b29; }
.sb-pending-actions { display: flex; gap: 8px; }

.sb-editor-section { margin-top: 18px; }
.sb-dialog-note { margin: 0 0 14px; color: var(--sb-muted); font-size: 13px; line-height: 1.8; }

/* ---------- Drag overlay ---------- */
.sb-drop-overlay {
  position: fixed; inset: 0; z-index: 3000;
  display: flex; align-items: center; justify-content: center;
  background: #f6efe0b3; backdrop-filter: blur(3px); pointer-events: none;
}
.sb-drop-card {
  padding: 28px 40px; border: 2px dashed #e0b766; border-radius: 18px; background: #fffdf9;
  color: #a06a1d; text-align: center; box-shadow: 0 18px 60px #96805624;
}
.sb-drop-card i { display: block; font-size: 40px; margin-bottom: 8px; }
.sb-drop-card p { margin: 0; font-size: 15px; font-weight: 600; }

@media (max-width: 760px) {
  .sb-stat-grid { grid-template-columns: minmax(0, 1fr); }
}
@media (max-width: 640px) {
  .sb-v2-grid { grid-template-columns: minmax(0, 1fr); }
  .sb-toolbar-actions { justify-content: flex-start; }
  .sb-stat-value { font-size: 26px; }
}
</style>
