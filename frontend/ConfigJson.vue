<template>
  <div id="config-json-container">
    <section class="sb-surface sb-push-surface">
      <div class="sb-push-heading">
        <div class="sb-push-heading-text">
          <h2>推送配置</h2>
          <p class="sb-section-description">以主播为根节点，每个推送目标（QQ 群 / 好友）都可以单独添加开播推送、下播推送、直播报告和动态推送。默认发送平台：<code>{{ getDefaultPlatform() }}</code></p>
        </div>
        <div class="sb-push-heading-actions">
          <el-dropdown trigger="click" @command="importJsonConfirm">
            <button type="button" class="sb-btn">导入 <i class="el-icon-arrow-down"></i></button>
            <el-dropdown-menu slot="dropdown">
              <el-dropdown-item command="file">从文件导入（2.0 / 3.0）</el-dropdown-item>
              <el-dropdown-item command="text">JSON 文本导入（2.0 / 3.0）</el-dropdown-item>
            </el-dropdown-menu>
          </el-dropdown>
          <el-dropdown trigger="click" :disabled="users.length === 0" @command="onExportCommand">
            <button type="button" class="sb-btn" :disabled="users.length === 0">导出 <i class="el-icon-arrow-down"></i></button>
            <el-dropdown-menu slot="dropdown">
              <el-dropdown-item command="file">导出为 datasource.json</el-dropdown-item>
              <el-dropdown-item command="copy">复制到剪贴板</el-dropdown-item>
            </el-dropdown-menu>
          </el-dropdown>
          <button type="button" class="sb-btn sb-primary" @click="openUpDialog()"><i class="el-icon-plus"></i> 添加主播</button>
        </div>
      </div>

      <div v-if="users.length > 0" class="sb-collection-bar">
        <div class="sb-chip-group" role="group" aria-label="筛选主播">
          <button v-for="item in filterOptions" :key="item.key" type="button" class="sb-chip"
                  :aria-pressed="String(filterMode === item.key)" @click="setFilter(item.key)">
            {{ item.label }}<span class="sb-count">{{ item.count }}</span>
          </button>
        </div>
        <div class="sb-collection-tools">
          <div class="sb-search">
            <i class="el-icon-search"></i>
            <input v-model="searchText" class="sb-input" type="search" placeholder="搜索昵称 / UID / 群号 / QQ">
          </div>
          <button type="button" class="sb-btn sb-small" @click="toggleAllCollapse">{{ allCollapsed ? '全部展开' : '全部收起' }}</button>
        </div>
      </div>

      <input id="jsonInput" type="file" style="display: none" accept=".json" @change="handleFileChange">

      <div v-if="users.length === 0" class="sb-empty">
        还没有任何推送主播。点击右上方 <strong>添加主播</strong>，或直接把 2.0「推送配置.json」/ 3.0「datasource.json」拖拽到页面中自动转换载入。
      </div>
      <div v-else-if="filteredUsers.length === 0" class="sb-empty">
        没有符合当前筛选条件的主播{{ searchText ? '（关键词：' + searchText + '）' : '' }}。
      </div>

      <article v-for="up in filteredUsers" :key="upKey(up)" class="sb-up"
               :class="{ 'is-disabled': !up.enabled, 'is-live': isLive(up), 'is-collapsed': isCollapsed(up) }">
        <header class="sb-up-head" @click="toggleCollapse(up)">
          <span class="sb-caret" aria-hidden="true"></span>
          <span class="sb-avatar" :class="{ 'is-live': isLive(up) }">
            <img v-if="faces[up.uid]" :src="faces[up.uid]" alt="">
            <span v-else>{{ upInitial(up) }}</span>
          </span>
          <div class="sb-up-meta">
            <div class="sb-up-name">
              <span class="sb-up-uname">{{ getUname(up.uid, up.platform) }}</span>
              <span v-if="isLive(up)" class="sb-badge sb-badge-live">直播中</span>
              <span v-if="!up.enabled" class="sb-badge sb-badge-off">已停用</span>
            </div>
            <div class="sb-up-sub">UID {{ up.uid }} · {{ up.platform }} · {{ up.targets.length }} 个推送目标 · {{ countRules(up) }} 条推送</div>
          </div>
          <div class="sb-up-actions" @click.stop>
            <SbSwitch v-model="up.enabled" :label="up.enabled ? '启用' : '停用'" title="启用或停用该主播"/>
            <button type="button" class="sb-btn sb-small" @click="openTargetDialog(up)"><i class="el-icon-plus"></i> 添加推送目标</button>
            <button type="button" class="sb-btn sb-small" @click="openUpDialog(up)">编辑主播</button>
            <button type="button" class="sb-btn sb-small sb-delete" @click="deleteUp(up)">删除主播</button>
          </div>
        </header>

        <div v-show="!isCollapsed(up)" class="sb-up-body">
          <div v-if="up.targets.length === 0" class="sb-empty sb-empty-small">
            还没有推送目标，点击上方“添加推送目标”选择要推送的 QQ 群或好友。
          </div>

          <div v-for="target in up.targets" :key="target.platform + ':' + target.type + ':' + target.id"
               class="sb-target" :class="{ 'is-disabled': !target.enabled }">
            <div class="sb-target-head">
              <span class="sb-target-kind" :class="target.type === 1 ? 'is-group' : 'is-friend'">{{ target.type === 1 ? '群' : '好友' }}</span>
              <span class="sb-target-id">{{ target.id }}</span>
              <span class="sb-path">{{ target.platform }}</span>
              <span v-if="!target.enabled" class="sb-badge sb-badge-off">已停用</span>
              <div class="sb-target-actions">
                <SbSwitch v-model="target.enabled" :label="target.enabled ? '启用' : '停用'" title="启用或停用该推送目标"/>
                <button type="button" class="sb-btn sb-small" @click="openTargetDialog(up, target)">{{ '编辑推送' + (target.type === 1 ? '群' : '好友') }}</button>
                <button type="button" class="sb-btn sb-small sb-delete" @click="deleteTarget(up, target)">{{ '删除推送' + (target.type === 1 ? '群' : '好友') }}</button>
              </div>
            </div>

            <div class="sb-push-list">
              <div v-if="target.live_on != null" class="sb-push" :class="{ 'is-off': !target.live_on.enabled }">
                <span class="sb-push-kind is-live-on">开播推送</span>
                <span class="sb-push-preview">{{ previewText(target.live_on.message) }}</span>
                <span class="sb-push-tags">
                  <span v-if="target.live_on.at_all && target.type === 1" class="sb-badge sb-badge-gold">@全体</span>
                </span>
                <div class="sb-push-actions">
                  <SbSwitch v-model="target.live_on.enabled" title="启用或停用开播推送"/>
                  <el-popover placement="left" width="340" trigger="hover">
                    <button slot="reference" type="button" class="sb-icon-btn" aria-label="查看开播推送内容"><i class="el-icon-view"></i></button>
                    <p class="view-text">{{ (target.live_on.at_all && target.type === 1 && !String(target.live_on.message || '').includes('{at=all}') ? '[@全体成员]\n' : '') + target.live_on.message }}</p>
                    <p v-if="target.live_on.reconnect_message" class="view-subtext">重连提示：{{ target.live_on.reconnect_message }}</p>
                  </el-popover>
                  <button type="button" class="sb-btn sb-small" @click="openLiveOnDialog(target)">编辑</button>
                  <button type="button" class="sb-btn sb-small sb-delete" @click="deleteLiveOn(target)">删除</button>
                </div>
              </div>

              <div v-if="target.live_off != null" class="sb-push" :class="{ 'is-off': !target.live_off.enabled }">
                <span class="sb-push-kind is-live-off">下播推送</span>
                <span class="sb-push-preview">{{ previewText(target.live_off.message) }}</span>
                <span class="sb-push-tags">
                  <span v-if="target.live_off.at_all && target.type === 1" class="sb-badge sb-badge-gold">@全体</span>
                </span>
                <div class="sb-push-actions">
                  <SbSwitch v-model="target.live_off.enabled" title="启用或停用下播推送"/>
                  <el-popover placement="left" width="340" trigger="hover">
                    <button slot="reference" type="button" class="sb-icon-btn" aria-label="查看下播推送内容"><i class="el-icon-view"></i></button>
                    <p class="view-text">{{ (target.live_off.at_all && target.type === 1 && !String(target.live_off.message || '').includes('{at=all}') ? '[@全体成员]\n' : '') + target.live_off.message }}</p>
                  </el-popover>
                  <button type="button" class="sb-btn sb-small" @click="openLiveOffDialog(target)">编辑</button>
                  <button type="button" class="sb-btn sb-small sb-delete" @click="deleteLiveOff(target)">删除</button>
                </div>
              </div>

              <div v-if="target.live_report != null" class="sb-push" :class="{ 'is-off': !target.live_report.enabled }">
                <span class="sb-push-kind is-report">直播报告</span>
                <span class="sb-push-preview">{{ reportSummary(target.live_report) }}</span>
                <span class="sb-push-tags"></span>
                <div class="sb-push-actions">
                  <SbSwitch v-model="target.live_report.enabled" title="启用或停用直播报告"/>
                  <span class="sb-icon-spacer"></span>
                  <button type="button" class="sb-btn sb-small" @click="openLiveReportDialog(target, up)">编辑</button>
                  <button type="button" class="sb-btn sb-small sb-delete" @click="deleteLiveReport(target)">删除</button>
                </div>
              </div>

              <div v-if="target.dynamic_update != null" class="sb-push" :class="{ 'is-off': !target.dynamic_update.enabled }">
                <span class="sb-push-kind is-dynamic">动态推送</span>
                <span class="sb-push-preview">{{ previewText(target.dynamic_update.message) }}</span>
                <span class="sb-push-tags">
                  <span v-if="target.dynamic_update.at_all && target.type === 1" class="sb-badge sb-badge-gold">@全体</span>
                  <span v-if="target.dynamic_update.only_self_origin" class="sb-badge sb-badge-info">仅自己原动态</span>
                  <span v-if="dynamicFilterText(target.dynamic_update)" class="sb-badge sb-badge-info">{{ dynamicFilterText(target.dynamic_update) }}</span>
                </span>
                <div class="sb-push-actions">
                  <SbSwitch v-model="target.dynamic_update.enabled" title="启用或停用动态推送"/>
                  <el-popover placement="left" width="340" trigger="hover">
                    <button slot="reference" type="button" class="sb-icon-btn" aria-label="查看动态推送内容"><i class="el-icon-view"></i></button>
                    <p class="view-text">{{ (target.dynamic_update.at_all && target.type === 1 && !String(target.dynamic_update.message || '').includes('{at=all}') ? '[@全体成员]\n' : '') + target.dynamic_update.message }}</p>
                  </el-popover>
                  <button type="button" class="sb-btn sb-small" @click="openDynamicUpdateDialog(target)">编辑</button>
                  <button type="button" class="sb-btn sb-small sb-delete" @click="deleteDynamicUpdate(target)">删除</button>
                </div>
              </div>

              <div v-if="target.customCount > 0" class="sb-push sb-push-custom">
                <i class="el-icon-info"></i>
                此目标还包含 {{ target.customCount }} 条自定义 / 其他处理器消息，保存时会原样保留（可通过顶部“编辑 JSON”查看修改）。
              </div>
            </div>

            <div v-if="up.platform === 'bilibili' && hasMissingPush(target)" class="sb-add-row">
              <button v-if="target.live_on == null" type="button" class="sb-add-btn" @click="openLiveOnDialog(target)"><i class="el-icon-plus"></i>添加开播推送</button>
              <button v-if="target.live_off == null" type="button" class="sb-add-btn" @click="openLiveOffDialog(target)"><i class="el-icon-plus"></i>添加下播推送</button>
              <button v-if="target.live_report == null" type="button" class="sb-add-btn" @click="openLiveReportDialog(target, up)"><i class="el-icon-plus"></i>添加直播报告</button>
              <button v-if="target.dynamic_update == null" type="button" class="sb-add-btn" @click="openDynamicUpdateDialog(target)"><i class="el-icon-plus"></i>添加动态推送</button>
            </div>
          </div>
        </div>
      </article>
    </section>

    <!-- JSON Text Import Dialog -->
    <el-dialog custom-class="roundDialog" title="JSON 导入（支持 2.0 / 3.0）" center :visible.sync="importJsonTextVisible"
               @opened="$refs.importJsonText && $refs.importJsonText.focus()">
      <el-form @submit.native.prevent>
        <el-form-item>
          <el-input ref="importJsonText" type="textarea" :autosize="{minRows: 14, maxRows: 22}" v-model="importJsonText"
                    resize="none" spellcheck="false" placeholder="粘贴 StarBot 2.0（推送配置.json）或 3.0（datasource.json）JSON 内容"/>
        </el-form-item>
      </el-form>
      <span slot="footer">
        <el-button type="primary" @click="onImportJsonText" plain>导入</el-button>
        <el-button @click="importJsonTextVisible = false" plain>关闭</el-button>
      </span>
    </el-dialog>

    <!-- Multi-bot 2.0 Platform Mapping Dialog -->
    <el-dialog custom-class="roundDialog" title="2.0 配置自动转换为 3.0" center :visible.sync="migrationVisible">
      <Tip>
        <span slot="title">多机器人发送平台</span>
        此 2.0 配置文件包含多个机器人，无法共用同一个默认发送器。请为每个机器人填写 StarBot 3.0 中对应的发送平台名称（不同机器人需不同名称），确认后自动转换并载入。
      </Tip>
      <el-form label-width="140px" @submit.native.prevent>
        <el-form-item v-for="route in pendingPlatforms" :key="route.qq" :label="'机器人 ' + route.qq">
          <el-input v-model="route.platform" placeholder="发送平台名称（如 qq-onebot）" @keyup.enter.native="completeLegacyImport"/>
        </el-form-item>
      </el-form>
      <span slot="footer">
        <el-button type="primary" @click="completeLegacyImport" plain>转换并导入</el-button>
        <el-button @click="migrationVisible = false" plain>取消</el-button>
      </span>
    </el-dialog>

    <!-- Add / Edit UP Dialog -->
    <el-dialog custom-class="roundDialog" :title="(isAdd ? '添加' : '编辑') + '主播'" center
               :visible.sync="upVisible" :before-close="cancel" @opened="$refs.upUidText && $refs.upUidText.focus()">
      <el-form label-width="100px" @submit.native.prevent>
        <el-form-item label="主播平台">
          <el-input v-model="upPlatform" placeholder="主播平台名称（默认 bilibili）"/>
        </el-form-item>
        <el-form-item label="主播UID">
          <el-input ref="upUidText" placeholder="主播UID（支持 16 位长 UID）" v-model="upUid" maxlength="20" show-word-limit
                    @keyup.enter.native="save"/>
        </el-form-item>
      </el-form>
      <span slot="footer">
        <el-button type="primary" @click="save" plain>{{ isAdd ? '添加' : '保存' }}</el-button>
        <el-button @click="cancel" plain>关闭</el-button>
      </span>
    </el-dialog>

    <!-- Add / Edit Target Dialog -->
    <el-dialog custom-class="roundDialog" :title="(isAdd ? '添加' : '编辑') + '推送目标'" center
               :visible.sync="targetVisible" :before-close="cancel" @opened="$refs.targetIdText && $refs.targetIdText.focus()">
      <el-form label-width="100px" @submit.native.prevent>
        <el-form-item label="发送平台">
          <el-select v-if="senderPlatforms && senderPlatforms.length" v-model="targetPlatform" filterable allow-create default-first-option
                     placeholder="选择或输入发送平台名称" style="width: 100%;">
            <el-option v-for="p in senderPlatforms" :key="p" :label="p" :value="p"/>
          </el-select>
          <el-input v-else v-model="targetPlatform" placeholder="发送平台名称（默认 qq-onebot）"/>
        </el-form-item>
        <el-form-item label="推送目标类型">
          <el-select v-model="targetType" placeholder="请选择" style="width: 100%;">
            <el-option label="群" value="1"/>
            <el-option label="好友" value="0"/>
          </el-select>
        </el-form-item>
        <el-form-item :label="targetType === '1' ? '群号' : 'QQ'">
          <el-input ref="targetIdText" v-model="targetId" maxlength="20" show-word-limit
                    :placeholder="targetType === '1' ? '群号' : 'QQ'" @keyup.enter.native="save"/>
        </el-form-item>
      </el-form>
      <span slot="footer">
        <el-button type="primary" @click="save" plain>{{ isAdd ? '添加' : '保存' }}</el-button>
        <el-button @click="cancel" plain>关闭</el-button>
      </span>
    </el-dialog>

    <!-- Add / Edit Live On Dialog (beta12) -->
    <el-dialog custom-class="roundDialog" :title="(isAdd ? '添加' : '编辑') + '开播推送'" center
               :visible.sync="liveOnVisible" :before-close="cancel" @opened="$refs.liveOnMessageText && $refs.liveOnMessageText.focus()">
      <Tip>
        <span slot="title">占位符模板说明（3.0-beta13）</span>
        占位符模板是指用 {} 括起来的内容，在推送消息时会被自动替换为真实内容；@全体成员已升级为下方独立开关（at_all）。<br/>
        <strong>可用的占位符如下：</strong>
        {uname} → 主播昵称，{title} → 直播间标题，{url} → 直播间链接，{cover} → 直播间封面图，{next} → 消息分条，
        {at=114514} → @指定QQ号，{face=表情ID} → QQ表情，{image_url=链接} → 网络图片，{image_path=路径} → 本地图片，{image_base64=base64字符串} → base64图片
      </Tip>
      <el-form label-width="110px" @submit.native.prevent>
        <el-form-item label="@全体成员">
          <el-switch v-model="liveOn.at_all" :disabled="currentTargetType !== 1"/>
          <span class="field-hint">{{ currentTargetType === 1 ? (liveOn.at_all ? '开启（at_all: true）' : '关闭') : '好友推送不支持 @全体成员' }}</span>
        </el-form-item>
        <el-form-item label="推送内容">
          <el-input ref="liveOnMessageText" type="textarea" :autosize="{minRows: 5}" v-model="liveOn.message"
                    resize="none" spellcheck="false" placeholder="推送内容"/>
        </el-form-item>
        <el-form-item label="短时重连提示">
          <el-input v-model="liveOn.reconnect_message" clearable placeholder="下播后短时间重连时的提示文案（留空不发送重连提示）"/>
        </el-form-item>
      </el-form>
      <span slot="footer">
        <el-button type="primary" @click="save" plain>{{ isAdd ? '添加' : '保存' }}</el-button>
        <el-button @click="cancel" plain>关闭</el-button>
      </span>
    </el-dialog>

    <!-- Add / Edit Live Off Dialog (beta12) -->
    <el-dialog custom-class="roundDialog" :title="(isAdd ? '添加' : '编辑') + '下播推送'" center
               :visible.sync="liveOffVisible" :before-close="cancel" @opened="$refs.liveOffMessageText && $refs.liveOffMessageText.focus()">
      <Tip>
        <span slot="title">占位符模板说明（3.0-beta13）</span>
        占位符模板是指用 {} 括起来的内容，在推送消息时会被自动替换为真实内容；@全体成员已升级为下方独立开关（at_all）。<br/>
        <strong>可用的占位符如下：</strong>
        {uname} → 主播昵称，{time} → 直播总时长，{hours}/{minutes}/{seconds} → 时/分/秒，{next} → 消息分条，
        {at=114514} → @指定QQ号，{face=表情ID} → QQ表情，{image_url=链接} → 网络图片，{image_path=路径} → 本地图片，{image_base64=base64字符串} → base64图片
      </Tip>
      <el-form label-width="100px" @submit.native.prevent>
        <el-form-item label="@全体成员">
          <el-switch v-model="liveOff.at_all" :disabled="currentTargetType !== 1"/>
          <span class="field-hint">{{ currentTargetType === 1 ? (liveOff.at_all ? '开启（at_all: true）' : '关闭') : '好友推送不支持 @全体成员' }}</span>
        </el-form-item>
        <el-form-item label="推送内容">
          <el-input ref="liveOffMessageText" type="textarea" :autosize="{minRows: 5}" v-model="liveOff.message"
                    resize="none" spellcheck="false" placeholder="推送内容"/>
        </el-form-item>
      </el-form>
      <span slot="footer">
        <el-button type="primary" @click="save" plain>{{ isAdd ? '添加' : '保存' }}</el-button>
        <el-button @click="cancel" plain>关闭</el-button>
      </span>
    </el-dialog>

    <!-- Add / Edit Live Report Dialog (beta12 48-field 8-group) -->
    <el-dialog custom-class="roundDialog starbot-report-dialog" :title="(isAdd ? '添加' : '编辑') + '直播报告'" center
               :visible.sync="liveReportVisible" :before-close="cancel">
      <Tip>
        <span slot="title">3.0-beta13 直播报告</span>
        选择分类设置需要显示的数据、榜单和图表（已适配 beta13 全部 8 个分组、48 项设置与大航海开通类型分布图）。榜单人数可设为 0～20，默认前 5 名，0 表示关闭。
      </Tip>
      <el-alert v-if="reportRankingAdjustments.length" type="warning" :closable="false" show-icon
                :title="'原配置的榜单人数超过 20：' + reportRankingAdjustments.map(item => item.label + ' ' + item.value + ' 人').join('、') + '。本次编辑已调整为 20 人，点击保存才写入配置；关闭不会改动原配置。'"
                style="margin-bottom: 16px;"/>
      <div class="report-mobile-category">
        <el-select aria-label="直播报告分类" :value="activeReportGroup" @change="selectReportGroup">
          <el-option v-for="group in reportGroups" :key="group.key" :value="group.key" :label="group.label"/>
          <el-option value="order" label="模块顺序"/>
        </el-select>
      </div>
      <div class="report-layout">
        <nav class="report-nav" aria-label="直播报告分类">
          <button class="report-nav-button" type="button" v-for="group in reportGroups" :key="group.key"
                  :class="{active: activeReportGroup === group.key}" :aria-pressed="activeReportGroup === group.key"
                  @click="selectReportGroup(group.key)">
            {{ group.label }}<span class="report-nav-dot" :class="{off: !liveReport.modules[group.key]}" aria-hidden="true"/>
          </button>
          <button class="report-nav-button" type="button" :class="{active: activeReportGroup === 'order'}"
                  :aria-pressed="activeReportGroup === 'order'" @click="selectReportGroup('order')">模块顺序</button>
        </nav>
        <div class="report-content">
          <section class="report-group" v-for="group in reportGroups" :key="group.key" v-show="activeReportGroup === group.key">
            <div class="report-group-header">
              <span>{{ group.label }}</span>
              <div class="report-group-toggle">
                <el-switch v-model="liveReport.modules[group.key]"
                           @change="onReportGroupChange(group, $event)"/>
                {{ liveReport.modules[group.key] ? '开' : '关' }}
              </div>
            </div>
            <el-form class="report-fields" label-width="160px">
              <el-form-item class="report-field" v-for="field in group.fields" :key="field.key" :label="field.label">
                <el-input-number v-if="field.ranking" :data-report-field="field.key" v-model="liveReport.modules[field.key]"
                                 title="可输入 0～20 的整数，0 表示关闭；显示人数不超过实际参与人数"
                                 :min="0" :max="reportRankingMax" :step="1" :precision="0" :disabled="!liveReport.modules[group.key]"/>
                <div class="report-field-toggle" v-else>
                  <el-switch v-model="liveReport.modules[field.key]" :disabled="!liveReport.modules[group.key]"/>
                  {{ liveReport.modules[field.key] ? '开' : '关' }}
                </div>
              </el-form-item>
            </el-form>
            <p class="report-sequence-help">模块关闭时保留子项设置；切换分类不会清空已填写的内容。</p>
          </section>
          <section class="report-group report-sequence" v-show="activeReportGroup === 'order'">
            <div class="report-group-header">报告模块顺序</div>
            <div class="report-sequence-row" v-for="(name, index) in liveReport.modules.sequence" :key="name + '-' + index">
              <span>{{ index + 1 }}. {{ reportModuleLabel(name) }}</span>
              <div class="report-sequence-actions">
                <el-button size="mini" :disabled="index === 0" @click="moveReportModule(index, -1)" plain>上移</el-button>
                <el-button size="mini" :disabled="index === liveReport.modules.sequence.length - 1" @click="moveReportModule(index, 1)" plain>下移</el-button>
                <el-button size="mini" type="danger" @click="liveReport.modules.sequence.splice(index, 1)" plain>移除</el-button>
              </div>
            </div>
            <div class="report-sequence-add">
              <el-select v-model="reportSequenceToAdd" placeholder="选择要添加的模块">
                <el-option v-for="group in sequenceGroups" :key="group.key"
                           :label="group.label" :value="group.sequence" :disabled="liveReport.modules.sequence.includes(group.sequence)"/>
              </el-select>
              <el-button @click="addReportModule" plain>添加</el-button>
            </div>
            <p class="report-sequence-help">分析模块需同时开启并列入顺序才会显示；移除后可重新添加，自定义模块顺序会保留。</p>
          </section>
        </div>
      </div>
      <span slot="footer">
        <el-button icon="el-icon-view" @click="openFullReportPreview" plain>预览直播报告</el-button>
        <el-button type="primary" @click="save" plain>{{ isAdd ? '添加' : '保存' }}</el-button>
        <el-button @click="cancel" plain>关闭</el-button>
      </span>
    </el-dialog>

    <!-- Full Native Live Report Preview Dialog -->
    <el-dialog custom-class="roundDialog starbot-full-report-dialog" title="预览直播报告" center
               :visible.sync="fullReportVisible" append-to-body>
      <p class="full-report-note">使用模拟数据，直接调用 StarBot 3.0-beta13 原生画师生成 PNG 图片。按当前开关、榜单人数和模块顺序展示，预览不会保存或应用配置。</p>
      <p class="full-report-note" role="status">{{ reportPreviewError || (reportPreviewPending ? '正在生成原生预览…' : '修改停止 150ms 后自动更新预览。') }}</p>
      <el-image v-if="fullReportPreviewUrl" :src="fullReportPreviewUrl" alt="StarBot 3.0-beta13 原生直播报告预览"/>
      <p v-else>{{ reportPreviewError || '正在生成完整报告…' }}</p>
      <span slot="footer">
        <el-button icon="el-icon-full-screen" :disabled="!fullReportPreviewUrl" @click="openFullscreenPreview" plain>全屏预览</el-button>
        <el-button @click="scheduleReportPreview(true)" plain>刷新预览</el-button>
        <el-button @click="fullReportVisible = false" plain>返回设置</el-button>
      </span>
    </el-dialog>

    <!-- Fullscreen live report preview -->
    <div v-if="fsPreviewVisible" ref="fsOverlay" class="sb-fs-preview" tabindex="-1" role="dialog" aria-label="直播报告全屏预览"
         @keydown.esc.stop.prevent="closeFullscreenPreview">
      <div class="sb-fs-toolbar">
        <div class="sb-fs-title">
          直播报告全屏预览
          <span class="sb-fs-hint">{{ reportPreviewPending ? '正在更新…' : (fsMode === 'width' ? '适应宽度 · 上下滚动查看' : '完整显示') }}</span>
        </div>
        <div class="sb-fs-actions">
          <button type="button" class="sb-fs-btn" @click="fsMode = fsMode === 'width' ? 'screen' : 'width'">{{ fsMode === 'width' ? '完整显示' : '适应宽度' }}</button>
          <button type="button" class="sb-fs-btn" :class="{ 'is-active': fsMode === 'actual' }" @click="fsMode = fsMode === 'actual' ? 'width' : 'actual'">原始大小</button>
          <a class="sb-fs-btn" :href="fullReportPreviewUrl" download="live-report-preview.png">下载图片</a>
          <button type="button" class="sb-fs-btn sb-fs-close" @click="closeFullscreenPreview">退出全屏（Esc）</button>
        </div>
      </div>
      <div class="sb-fs-body" :class="'is-' + fsMode" @click.self="closeFullscreenPreview">
        <img v-if="fullReportPreviewUrl" :src="fullReportPreviewUrl" alt="StarBot 3.0-beta13 原生直播报告全屏预览">
        <p v-else class="sb-fs-empty">{{ reportPreviewError || '正在生成完整报告…' }}</p>
      </div>
    </div>

    <!-- Add / Edit Dynamic Update Dialog (beta12) -->
    <el-dialog custom-class="roundDialog" :title="(isAdd ? '添加' : '编辑') + '动态推送'" :before-close="cancel" center
               :visible.sync="dynamicUpdateVisible" @opened="$refs.dynamicUpdateMessageText && $refs.dynamicUpdateMessageText.focus()">
      <Tip>
        <span slot="title">占位符模板说明（3.0-beta13）</span>
        占位符模板是指用 {} 括起来的内容，在推送消息时会被自动替换为真实内容；@全体成员已升级为下方独立开关（at_all）。<br/>
        <strong>可用的占位符如下：</strong>
        {uname} → 主播昵称，{action} → 动态操作类型（发表了新动态、转发了新动态、投稿了新视频…），
        {url} → 动态链接，{picture} → 动态图片，{next} → 消息分条，
        {at=114514} → @指定QQ号，{face=表情ID} → QQ表情，{image_url=链接} → 网络图片，{image_path=路径} → 本地图片，{image_base64=base64字符串} → base64图片
      </Tip>
      <el-form label-width="120px" @submit.native.prevent>
        <el-form-item label="@全体成员">
          <el-switch v-model="dynamicUpdate.at_all" :disabled="currentTargetType !== 1"/>
          <span class="field-hint">{{ currentTargetType === 1 ? (dynamicUpdate.at_all ? '开启（at_all: true）' : '关闭') : '好友推送不支持 @全体成员' }}</span>
        </el-form-item>
        <el-form-item label="推送内容">
          <el-input ref="dynamicUpdateMessageText" type="textarea" :autosize="{minRows: 5}"
                    v-model="dynamicUpdate.message" resize="none" spellcheck="false" placeholder="推送内容"/>
        </el-form-item>
        <el-form-item label="仅转发自己动态">
          <el-switch v-model="dynamicUpdate.only_self_origin"/>
          <span class="field-hint">开启后仅推送主播转发自己原动态的内容（only_self_origin）</span>
        </el-form-item>
        <el-form-item label="动态类型白名单">
          <el-select v-model="dynamicUpdate.white_list" multiple clearable placeholder="留空表示不限制（支持多选）" style="width: 100%;">
            <el-option v-for="item in dynamicTypes" :key="item.type" :label="item.label + ' (' + item.type + ')'" :value="item.type"/>
          </el-select>
        </el-form-item>
        <el-form-item label="动态类型黑名单">
          <el-select v-model="dynamicUpdate.black_list" multiple clearable placeholder="留空表示不排除（支持多选）" style="width: 100%;">
            <el-option v-for="item in dynamicTypes" :key="item.type" :label="item.label + ' (' + item.type + ')'" :value="item.type"/>
          </el-select>
        </el-form-item>
      </el-form>
      <span slot="footer">
        <el-button type="primary" @click="save" plain>{{ isAdd ? '添加' : '保存' }}</el-button>
        <el-button @click="cancel" plain>关闭</el-button>
      </span>
    </el-dialog>
  </div>
</template>

<script>
import Tip from './Tip'
import Special from './Special'
import Warning from './Warning'
import Danger from './Danger'
import SbSwitch from './SbSwitch'
import {
  importUserConfig,
  exportUserConfig,
  normalizeIdentifier,
  DEFAULT_TARGET_PLATFORM,
  DEFAULT_RECONNECT_MESSAGE,
  DYNAMIC_TYPES,
  REPORT_GROUPS,
  REPORT_RANKING_MAX,
  createLiveReportEditor
} from './configMigration'
import { createReportPreviewScheduler } from './reportPreview'

const PUSH_KEYS = ['live_on', 'live_off', 'live_report', 'dynamic_update']

export default {
  name: 'ConfigJson',
  components: { Tip, Special, Warning, Danger, SbSwitch },
  props: {
    reportPreviewRenderer: { type: Function, default: null },
    senderPlatforms: { type: Array, default: () => [] },
    defaultPlatformHint: { type: String, default: '' },
    liveUids: { type: Array, default: () => [] },
    eventToHandlerMap: { type: Object, default: () => ({}) }
  },
  data () {
    return {
      users: [],
      searchText: '',
      filterMode: 'all',
      collapsed: {},
      faces: {},
      fsPreviewVisible: false,
      fsMode: 'width',
      migrationVisible: false,
      pendingLegacy: null,
      pendingPlatforms: [],
      importJsonTextVisible: false,
      importJsonText: '',
      unames: {},
      isAdd: false,
      currentTargetType: 1,
      previewContext: { uid: '', uname: '' },
      save: () => {},
      cancel: () => {},
      upVisible: false,
      upUid: '',
      upPlatform: 'bilibili',
      targetVisible: false,
      targetType: '1',
      targetId: '',
      targetPlatform: DEFAULT_TARGET_PLATFORM,
      liveOnVisible: false,
      liveOn: {
        enabled: true,
        at_all: true,
        message: '{uname} 正在直播 {title}\n{url}{next}{cover}',
        reconnect_message: DEFAULT_RECONNECT_MESSAGE
      },
      liveOffVisible: false,
      liveOff: {
        enabled: true,
        at_all: false,
        message: '{uname} 直播结束了'
      },
      liveReportVisible: false,
      liveReport: createLiveReportEditor(),
      reportGroups: REPORT_GROUPS,
      reportRankingMax: REPORT_RANKING_MAX,
      reportRankingAdjustments: [],
      activeReportGroup: 'enableBasicInfo',
      reportPreviewPending: false,
      reportPreviewError: '',
      fullReportVisible: false,
      fullReportPreviewUrl: '',
      reportSequenceToAdd: '',
      dynamicTypes: DYNAMIC_TYPES,
      dynamicUpdateVisible: false,
      dynamicUpdate: {
        enabled: true,
        at_all: false,
        message: '{uname} {action}\n{url}{next}{picture}',
        white_list: [],
        black_list: [],
        only_self_origin: false
      }
    }
  },
  computed: {
    sequenceGroups () {
      return this.reportGroups.filter(group => Boolean(group.sequence))
    },
    liveSet () {
      return new Set((this.liveUids || []).map(String))
    },
    summary () {
      let enabled = 0
      let targets = 0
      let enabledTargets = 0
      let rules = 0
      let live = 0
      const liveNames = []
      const biliUids = []
      this.users.forEach(up => {
        if (up.enabled) enabled++
        if (up.enabled && up.platform === 'bilibili') biliUids.push(String(up.uid))
        if (this.isLive(up)) {
          live++
          const name = this.getUname(up.uid, up.platform)
          liveNames.push(name === '昵称未获取' ? ('UID ' + up.uid) : name)
        }
        ;(up.targets || []).forEach(target => {
          targets++
          if (up.enabled && target.enabled) enabledTargets++
          rules += PUSH_KEYS.filter(key => target[key] != null).length
        })
      })
      return {
        total: this.users.length,
        enabled,
        disabled: this.users.length - enabled,
        live,
        liveNames,
        targets,
        enabledTargets,
        rules,
        biliUids
      }
    },
    filterOptions () {
      const s = this.summary
      return [
        { key: 'all', label: '全部', count: s.total },
        { key: 'live', label: '直播中', count: s.live },
        { key: 'enabled', label: '已启用', count: s.enabled },
        { key: 'disabled', label: '已停用', count: s.disabled }
      ]
    },
    allCollapsed () {
      return this.users.length > 0 && this.users.every(up => Boolean(this.collapsed[this.upKey(up)]))
    },
    filteredUsers () {
      const q = (this.searchText || '').trim().toLowerCase()
      const mode = this.filterMode
      return this.users.filter(up => {
        if (mode === 'live' && !this.isLive(up)) return false
        if (mode === 'enabled' && !up.enabled) return false
        if (mode === 'disabled' && up.enabled) return false
        if (!q) return true
        const uid = String(up.uid || '').toLowerCase()
        const uname = String(this.getUname(up.uid, up.platform) || '').toLowerCase()
        if (uid.includes(q) || uname.includes(q)) return true
        return (up.targets || []).some(t =>
          String(t.id || '').toLowerCase().includes(q) ||
          String(t.platform || '').toLowerCase().includes(q)
        )
      })
    }
  },
  watch: {
    summary: {
      immediate: true,
      handler (val) { this.$emit('summary', val) }
    },
    fullReportVisible (visible) {
      if (visible) this.notifyHostViewport()
      if (!visible) this.closeFullscreenPreview()
      if (visible) this.scheduleReportPreview(true)
      else {
        if (this._reportPreviewScheduler) this._reportPreviewScheduler.cancel()
        this.reportPreviewPending = false
      }
    },
    fullReportPreviewUrl (val) {
      if (this._hostFsOpen && window.parent && window.parent !== window) {
        window.parent.postMessage({ type: 'starbot-push-preview-update', url: val || '', pending: this.reportPreviewPending }, window.location.origin)
      }
    },
    reportPreviewPending (val) {
      if (this._hostFsOpen && window.parent && window.parent !== window) {
        window.parent.postMessage({ type: 'starbot-push-preview-update', url: this.fullReportPreviewUrl || '', pending: val }, window.location.origin)
      }
    },
    upVisible (v) { if (v) this.notifyHostViewport() },
    targetVisible (v) { if (v) this.notifyHostViewport() },
    liveOnVisible (v) { if (v) this.notifyHostViewport() },
    liveOffVisible (v) { if (v) this.notifyHostViewport() },
    dynamicUpdateVisible (v) { if (v) this.notifyHostViewport() },
    importJsonTextVisible (v) { if (v) this.notifyHostViewport() },
    migrationVisible (v) { if (v) this.notifyHostViewport() },
    liveReport: {
      deep: true,
      handler () { if (this.fullReportVisible) this.scheduleReportPreview() }
    },
    liveReportVisible (visible) {
      if (visible) this.notifyHostViewport()
      if (!visible) {
        this.fullReportVisible = false
        if (this._reportPreviewScheduler) this._reportPreviewScheduler.cancel()
      }
    },
    users: {
      handler () {
        this.$emit('modify')
      },
      immediate: false,
      deep: true
    }
  },
  mounted () {
    this._onHostFsMsg = event => {
      if (event.origin !== window.location.origin) return
      if (event.data && event.data.type === 'starbot-push-preview-closed') {
        this._hostFsOpen = false
      }
    }
    window.addEventListener('message', this._onHostFsMsg)
  },
  beforeDestroy () {
    if (this._reportPreviewScheduler) this._reportPreviewScheduler.cancel()
    if (this._onFullscreenChange) document.removeEventListener('fullscreenchange', this._onFullscreenChange)
    if (this._onHostFsMsg) window.removeEventListener('message', this._onHostFsMsg)
  },
  methods: {
    notifyHostViewport () {
      if (window.parent && window.parent !== window) {
        window.parent.postMessage({ type: 'starbot-push-request-viewport' }, window.location.origin)
      }
    },
    openFullscreenPreview () {
      if (!this.fullReportPreviewUrl) return
      if (window.parent && window.parent !== window && document.body.classList.contains('is-embedded')) {
        this._hostFsOpen = true
        const title = this.previewContext && this.previewContext.uname
          ? ('直播报告全屏预览 · ' + this.previewContext.uname)
          : '直播报告全屏预览'
        window.parent.postMessage({
          type: 'starbot-push-preview-open',
          url: this.fullReportPreviewUrl,
          pending: this.reportPreviewPending,
          title
        }, window.location.origin)
        return
      }
      this.fsMode = 'screen'
      this.fsPreviewVisible = true
      if (!this._onFullscreenChange) {
        this._onFullscreenChange = () => {
          if (!document.fullscreenElement && this.fsPreviewVisible && this._fsNative) {
            this._fsNative = false
            this.fsPreviewVisible = false
          }
        }
        document.addEventListener('fullscreenchange', this._onFullscreenChange)
      }
      this.$nextTick(() => {
        const el = this.$refs.fsOverlay
        if (!el) return
        el.focus()
        if (el.requestFullscreen && document.fullscreenEnabled) {
          el.requestFullscreen().then(() => { this._fsNative = true }).catch(() => { this._fsNative = false })
        }
      })
    },
    closeFullscreenPreview () {
      if (this._hostFsOpen && window.parent && window.parent !== window) {
        this._hostFsOpen = false
        window.parent.postMessage({ type: 'starbot-push-preview-close' }, window.location.origin)
      }
      if (!this.fsPreviewVisible) return
      const native = this._fsNative
      this._fsNative = false
      this.fsPreviewVisible = false
      if (native && document.fullscreenElement && document.exitFullscreen) {
        document.exitFullscreen().catch(() => {})
      }
    },
    upKey (up) {
      return up.platform + ':' + up.uid
    },
    isLive (up) {
      return up.platform === 'bilibili' && Boolean(up.enabled) && this.liveSet.has(String(up.uid))
    },
    setFilter (mode) {
      this.filterMode = mode
      this.$emit('filter-change', mode)
    },
    isCollapsed (up) {
      return Boolean(this.collapsed[this.upKey(up)])
    },
    toggleCollapse (up) {
      const key = this.upKey(up)
      this.$set(this.collapsed, key, !this.collapsed[key])
    },
    toggleAllCollapse () {
      const target = !this.allCollapsed
      const next = {}
      this.users.forEach(up => { next[this.upKey(up)] = target })
      this.collapsed = next
    },
    upInitial (up) {
      const name = this.getUname(up.uid, up.platform)
      return name && name !== '昵称未获取' ? name.slice(0, 1) : String(up.uid).slice(-2)
    },
    countRules (up) {
      return (up.targets || []).reduce((sum, target) => sum + PUSH_KEYS.filter(key => target[key] != null).length, 0)
    },
    hasMissingPush (target) {
      return PUSH_KEYS.some(key => target[key] == null)
    },
    previewText (text) {
      const value = String(text == null ? '' : text).replace(/\{next\}/g, ' · ').replace(/\s*\n\s*/g, ' ').trim()
      return value || '（空消息）'
    },
    reportSummary (report) {
      const modules = (report && report.modules) || {}
      const on = this.reportGroups.filter(group => modules[group.key]).length
      return '已开启 ' + on + ' / ' + this.reportGroups.length + ' 个分析模块 · 顺序 ' + ((modules.sequence || []).length) + ' 项'
    },
    dynamicFilterText (section) {
      if (section.white_list && section.white_list.length) return '仅推送 ' + section.white_list.length + ' 种类型'
      if (section.black_list && section.black_list.length) return '排除 ' + section.black_list.length + ' 种类型'
      return ''
    },
    onExportCommand (command) {
      if (command === 'copy') this.copyJson()
      else this.exportJson()
    },
    openFullReportPreview () {
      if (this.liveReportVisible) {
        this.fullReportPreviewUrl = ''
        this.fullReportVisible = true
      }
    },
    scheduleReportPreview (immediate = false) {
      if (!this.liveReportVisible || !this.fullReportVisible) return
      if (!this.reportPreviewRenderer) {
        this.reportPreviewError = '未连接原生预览服务'
        return
      }
      this.reportPreviewPending = true
      this.reportPreviewError = ''
      if (!this._reportPreviewScheduler) {
        this._reportPreviewScheduler = createReportPreviewScheduler({
          render: (modules, signal) => this.reportPreviewRenderer(modules, signal, this.previewContext),
          onResult: dataImage => {
            this.fullReportPreviewUrl = dataImage
            this.reportPreviewPending = false
          },
          onError: err => {
            this.reportPreviewPending = false
            this.fullReportPreviewUrl = ''
            this.reportPreviewError = (err && err.message) || '预览生成失败，请点击刷新预览重试。'
          }
        })
      }
      this._reportPreviewScheduler.schedule(this.liveReport.modules, immediate)
    },
    getDefaultPlatform () {
      return (this.defaultPlatformHint && this.defaultPlatformHint.trim()) || DEFAULT_TARGET_PLATFORM
    },
    importJsonConfirm (type) {
      const open = () => {
        if (type === 'file') this.importJson()
        else this.onOpenImportJsonText()
      }
      if (this.users.length === 0) return open()
      this.$confirm('当前页面已存在数据，继续导入会覆盖这些数据，是否继续?', '提示', {
        confirmButtonText: '确定', cancelButtonText: '取消', type: 'warning', roundButton: true
      }).then(open).catch(() => {})
    },
    importJson () {
      const el = document.getElementById('jsonInput')
      if (el) el.click()
    },
    handleFileChange (e) {
      const file = e.target.files[0]
      if (!file) return
      e.target.value = ''
      const reader = new FileReader()
      reader.onload = event => this.onImportJson(String(event.target.result || '').trim())
      reader.onerror = () => this.$message.error({ message: '文件读取失败' })
      reader.readAsText(file)
    },
    onOpenImportJsonText () {
      this.importJsonText = ''
      this.importJsonTextVisible = true
    },
    onImportJsonText () {
      this.onImportJson(this.importJsonText.trim())
    },
    showMigrationWarnings (warnings) {
      if (warnings && warnings.length) {
        this.$message.warning({ message: warnings.join('；'), duration: 12000, showClose: true })
      }
    },
    onImportJson (json, { silent = false, sourceFilename = '' } = {}) {
      try {
        const result = importUserConfig(json, {
          defaultTargetPlatform: this.getDefaultPlatform(),
          eventToHandlerMap: this.eventToHandlerMap
        })
        if (result.requiredPlatforms) {
          this.pendingLegacy = result.legacy
          this.pendingPlatforms = result.requiredPlatforms
          this.migrationVisible = true
          return { ok: false, needsMapping: true }
        }
        this.applyImportedUsers(result, { silent, sourceFilename })
        return {
          ok: true,
          version: result.version,
          upgradedLegacyV3: Boolean(result.upgradedLegacyV3),
          userCount: result.users.length
        }
      } catch (err) {
        this.$message.error({ message: (err && err.message) || 'JSON 格式不正确' })
        return { ok: false, error: err }
      }
    },
    completeLegacyImport () {
      try {
        const botPlatforms = {}
        this.pendingPlatforms.forEach(route => {
          if (!route.platform || !route.platform.trim()) throw new Error('请填写机器人 ' + route.qq + ' 的发送平台名称')
          botPlatforms[route.qq] = route.platform.trim()
        })
        const result = importUserConfig(this.pendingLegacy, { botPlatforms })
        this.applyImportedUsers(result, { silent: false })
        this.pendingLegacy = null
        this.pendingPlatforms = []
        this.$emit('imported', { version: 2, userCount: result.users.length })
      } catch (err) {
        this.$message.error({ message: err.message })
      }
    },
    applyImportedUsers (result, { silent = false, sourceFilename = '' } = {}) {
      this.users = result.users
      this.importJsonTextVisible = false
      this.migrationVisible = false

      if (!silent) {
        const label = sourceFilename ? ('「' + sourceFilename + '」') : ''
        const message = result.version === 2
          ? ('已自动将 2.0 配置' + label + '转换为 3.0-beta13 格式（共 ' + result.users.length + ' 位主播），点击顶部“保存并应用”即可生效')
          : result.upgradedLegacyV3
            ? ('已自动将旧版 3.0 配置' + label + '升级为 3.0-beta13 格式（共 ' + result.users.length + ' 位主播），点击顶部“保存并应用”即可生效')
            : ('3.0 配置' + label + '导入成功（共 ' + result.users.length + ' 位主播）~')
        const warnings = result.warnings || []
        if (warnings.length) {
          this.$message.warning({ message: message + '；' + warnings.join('；'), duration: 12000, showClose: true })
        } else {
          this.$message.success({ message })
        }
      }

      const uids = this.users.filter(up => up.platform === 'bilibili' && !(up.uid in this.unames)).map(up => up.uid)
      if (uids.length && this.$axios) {
        this.$axios.post('/deploy/getUnameBatch', { uids: uids.join(',') }).then(response => {
          const data = response && response.data
          if (data && data.code >= 0 && data.data) {
            Object.keys(data.data).forEach(uid => {
              if (data.data[uid]) this.$set(this.unames, uid, data.data[uid])
            })
            if (data.faces) Object.keys(data.faces).forEach(uid => { if (data.faces[uid]) this.$set(this.faces, uid, data.faces[uid]) })
          }
        }).catch(() => {})
      }
    },
    getExportObject () {
      try {
        const result = exportUserConfig(this.users)
        this.showMigrationWarnings(result.warnings)
        return result.config
      } catch (err) {
        this.$message.error({ message: err.message })
        return null
      }
    },
    getConfigJson () {
      const cfg = this.getExportObject()
      return cfg == null ? null : JSON.stringify(cfg, null, 2)
    },
    exportJson () {
      const jsonString = this.getConfigJson()
      if (jsonString == null) return
      const blob = new Blob([jsonString], { type: 'application/json' })
      const url = URL.createObjectURL(blob)
      const link = document.createElement('a')
      link.href = url
      link.download = 'datasource.json'
      document.body.appendChild(link)
      link.click()
      URL.revokeObjectURL(url)
      document.body.removeChild(link)
      this.$emit('save')
    },
    copyJson () {
      const jsonString = this.getConfigJson()
      if (jsonString == null) return
      const el = document.createElement('textarea')
      el.style.position = 'absolute'
      el.style.left = '-9999px'
      el.value = jsonString
      document.body.appendChild(el)
      el.select()
      document.execCommand('copy')
      document.body.removeChild(el)
      this.$message.success({ message: '复制成功~' })
      this.$emit('save')
    },
    getUname (uid, platform) {
      return platform === 'bilibili' && uid in this.unames ? this.unames[uid] : '昵称未获取'
    },
    async openUpDialog (up = null) {
      const saved = new Promise(resolve => {
        this.isAdd = up == null
        this.upUid = up == null ? '' : String(up.uid)
        this.upPlatform = up == null ? 'bilibili' : up.platform
        this.upVisible = true
        this.save = () => {
          try {
            const uid = normalizeIdentifier(this.upUid, 'uid')
            const platform = this.upPlatform.trim()
            if (!platform) throw new Error('主播平台不能为空')
            if (this.users.some(other => other !== up && other.platform === platform && String(other.uid) === String(uid))) {
              throw new Error('此平台下的主播已存在')
            }
            resolve(true)
          } catch (err) {
            this.$message.error({ message: err.message })
          }
        }
        this.cancel = () => { this.upVisible = false; resolve(false) }
      })
      if (!await saved) return
      const uid = normalizeIdentifier(this.upUid, 'uid')
      const platform = this.upPlatform.trim()
      if (up == null) this.users.push({ uid, platform, enabled: true, targets: [] })
      else { up.uid = uid; up.platform = platform }
      if (platform === 'bilibili' && this.$axios) {
        this.$axios.post('/deploy/getUname', { uid }).then(response => {
          if (response && response.data && response.data.code >= 0 && response.data.data) {
            this.$set(this.unames, uid, response.data.data)
          }
          if (response && response.data && response.data.faces && response.data.faces[uid]) {
            this.$set(this.faces, uid, response.data.faces[uid])
          }
        }).catch(() => {})
      }
      this.upVisible = false
      this.$message.success({ message: up == null ? '添加成功~' : '修改成功~' })
    },
    deleteUp (up) {
      return this.$confirm('删除主播 (UID: ' + up.uid + ') 会删除其推送目标，是否确认?', '提示', {
        confirmButtonText: '确定', cancelButtonText: '取消', type: 'warning', roundButton: true
      }).then(() => {
        this.users = this.users.filter(other => other !== up)
      }).catch(() => {})
    },
    async openTargetDialog (up, target = null) {
      const saved = new Promise(resolve => {
        this.isAdd = target == null
        this.targetPlatform = target == null ? this.getDefaultPlatform() : target.platform
        this.targetType = target == null ? '1' : String(target.type)
        this.targetId = target == null ? '' : String(target.id)
        this.targetVisible = true
        this.save = () => {
          try {
            const platform = String(this.targetPlatform || '').trim()
            if (!platform) throw new Error('发送平台不能为空，请填写部署配置中的发送器名称')
            if (this.targetType !== '0' && this.targetType !== '1') throw new Error('推送目标类型不正确')
            const id = normalizeIdentifier(this.targetId, 'num')
            const type = Number(this.targetType)
            if (up.targets.some(other => other !== target && other.platform === platform && other.type === type && String(other.id) === String(id))) {
              throw new Error('此发送平台下的推送目标已存在')
            }
            resolve(true)
          } catch (err) {
            this.$message.error({ message: err.message })
          }
        }
        this.cancel = () => { this.targetVisible = false; resolve(false) }
      })
      if (!await saved) return
      const platform = String(this.targetPlatform || '').trim()
      const type = Number(this.targetType)
      const id = normalizeIdentifier(this.targetId, 'num')
      if (target == null) {
        up.targets.push({
          platform, type, id, enabled: true, customCount: 0,
          live_on: null, live_off: null, live_report: null, dynamic_update: null
        })
      } else {
        target.platform = platform
        target.type = type
        target.id = id
        if (type !== 1) {
          if (target.live_on) target.live_on.at_all = false
          if (target.live_off) target.live_off.at_all = false
          if (target.dynamic_update) target.dynamic_update.at_all = false
        }
      }
      this.targetVisible = false
      this.$message.success({ message: target == null ? '添加成功~' : '修改成功~' })
    },
    deleteTarget (up, target) {
      return this.$confirm('删除此推送目标会删除其推送配置，是否确认?', '提示', {
        confirmButtonText: '确定', cancelButtonText: '取消', type: 'warning', roundButton: true
      }).then(() => {
        up.targets = up.targets.filter(other => other !== target)
      }).catch(() => {})
    },
    async openLiveOnDialog (target) {
      this.currentTargetType = target.type
      const promise = new Promise(resolve => {
        this.isAdd = target.live_on == null
        if (target.live_on == null) {
          this.liveOn = {
            enabled: true,
            at_all: target.type === 1,
            message: '{uname} 正在直播 {title}\n{url}{next}{cover}',
            reconnect_message: DEFAULT_RECONNECT_MESSAGE
          }
        } else {
          this.liveOn = {
            enabled: target.live_on.enabled,
            at_all: target.type === 1 ? Boolean(target.live_on.at_all) : false,
            message: target.live_on.message,
            reconnect_message: typeof target.live_on.reconnect_message === 'string'
              ? target.live_on.reconnect_message
              : DEFAULT_RECONNECT_MESSAGE
          }
        }
        this.liveOnVisible = true
        this.save = () => {
          if (target.type !== 1 && (this.liveOn.at_all || /\{atall\}|\{at=all\}/.test(this.liveOn.message))) {
            this.$message.error({ message: '好友推送目标不支持 @全体成员~' })
            return
          }
          resolve(true)
        }
        this.cancel = () => { resolve(false); this.liveOnVisible = false }
      })
      if (!await promise) return
      target.live_on = {
        enabled: this.liveOn.enabled,
        at_all: target.type === 1 ? Boolean(this.liveOn.at_all) : false,
        message: this.liveOn.message,
        reconnect_message: this.liveOn.reconnect_message || ''
      }
      this.liveOnVisible = false
      this.$message.success({ message: this.isAdd ? '添加成功~' : '修改成功~' })
    },
    deleteLiveOn (target) {
      target.live_on = null
    },
    async openLiveOffDialog (target) {
      this.currentTargetType = target.type
      const promise = new Promise(resolve => {
        this.isAdd = target.live_off == null
        if (target.live_off == null) {
          this.liveOff = {
            enabled: true,
            at_all: false,
            message: '{uname} 直播结束了'
          }
        } else {
          this.liveOff = {
            enabled: target.live_off.enabled,
            at_all: target.type === 1 ? Boolean(target.live_off.at_all) : false,
            message: target.live_off.message
          }
        }
        this.liveOffVisible = true
        this.save = () => {
          if (target.type !== 1 && (this.liveOff.at_all || /\{atall\}|\{at=all\}/.test(this.liveOff.message))) {
            this.$message.error({ message: '好友推送目标不支持 @全体成员~' })
            return
          }
          resolve(true)
        }
        this.cancel = () => { resolve(false); this.liveOffVisible = false }
      })
      if (!await promise) return
      target.live_off = {
        enabled: this.liveOff.enabled,
        at_all: target.type === 1 ? Boolean(this.liveOff.at_all) : false,
        message: this.liveOff.message
      }
      this.liveOffVisible = false
      this.$message.success({ message: this.isAdd ? '添加成功~' : '修改成功~' })
    },
    deleteLiveOff (target) {
      target.live_off = null
    },
    selectReportGroup (name) {
      if (name === 'order' || this.reportGroups.some(group => group.key === name)) this.activeReportGroup = name
    },
    onReportGroupChange (group, enabled) {
      if (enabled && group.sequence && !this.liveReport.modules.sequence.includes(group.sequence)) {
        this.liveReport.modules.sequence.push(group.sequence)
      }
    },
    reportModuleLabel (name) {
      const group = this.reportGroups.find(group => group.sequence === name)
      return group ? group.label : name
    },
    moveReportModule (index, offset) {
      const sequence = this.liveReport.modules.sequence
      const destination = index + offset
      if (destination < 0 || destination >= sequence.length) return
      sequence.splice(destination, 0, sequence.splice(index, 1)[0])
    },
    addReportModule () {
      const name = this.reportSequenceToAdd
      if (name && !this.liveReport.modules.sequence.includes(name)) this.liveReport.modules.sequence.push(name)
      this.reportSequenceToAdd = ''
    },
    async openLiveReportDialog (target, up = null) {
      this.isAdd = target.live_report == null
      this.previewContext = {
        uid: up ? String(up.uid || '') : '',
        uname: up ? (this.unames[up.uid] || '') : ''
      }
      this.liveReport = createLiveReportEditor(target.live_report)
      this.reportRankingAdjustments = []
      this.reportGroups.flatMap(group => group.fields).filter(field => field.ranking).forEach(field => {
        const value = this.liveReport.modules[field.key]
        if (value > this.reportRankingMax) {
          this.reportRankingAdjustments.push({ key: field.key, label: field.label, value })
          this.liveReport.modules[field.key] = this.reportRankingMax
        }
      })
      this.fullReportVisible = false
      this.fullReportPreviewUrl = ''
      this.activeReportGroup = 'enableBasicInfo'
      this.reportSequenceToAdd = ''
      const promise = new Promise(resolve => {
        this.liveReportVisible = true
        this.save = () => {
          try {
            createLiveReportEditor(this.liveReport)
            this.reportGroups.flatMap(group => group.fields).filter(field => field.ranking).forEach(field => {
              if (this.liveReport.modules[field.key] > this.reportRankingMax) {
                throw new Error(field.label + '人数只能设置为 0～' + this.reportRankingMax)
              }
            })
            resolve(true)
          } catch (err) {
            this.$message.error({ message: err.message })
          }
        }
        this.cancel = () => { resolve(false); this.liveReportVisible = false }
      })
      if (!await promise) return
      target.live_report = createLiveReportEditor(this.liveReport)
      this.liveReportVisible = false
      this.$message.success({ message: this.isAdd ? '添加成功~' : '修改成功~' })
    },
    deleteLiveReport (target) {
      target.live_report = null
    },
    async openDynamicUpdateDialog (target) {
      this.currentTargetType = target.type
      const promise = new Promise(resolve => {
        this.isAdd = target.dynamic_update == null
        if (target.dynamic_update == null) {
          this.dynamicUpdate = {
            enabled: true,
            at_all: false,
            message: '{uname} {action}\n{url}{next}{picture}',
            white_list: [],
            black_list: [],
            only_self_origin: false
          }
        } else {
          this.dynamicUpdate = {
            enabled: target.dynamic_update.enabled,
            at_all: target.type === 1 ? Boolean(target.dynamic_update.at_all) : false,
            message: target.dynamic_update.message,
            white_list: Array.isArray(target.dynamic_update.white_list) ? target.dynamic_update.white_list.slice() : [],
            black_list: Array.isArray(target.dynamic_update.black_list) ? target.dynamic_update.black_list.slice() : [],
            only_self_origin: Boolean(target.dynamic_update.only_self_origin)
          }
        }
        this.dynamicUpdateVisible = true
        this.save = () => {
          if (target.type !== 1 && (this.dynamicUpdate.at_all || /\{atall\}|\{at=all\}/.test(this.dynamicUpdate.message))) {
            this.$message.error({ message: '好友推送目标不支持 @全体成员~' })
            return
          }
          if (this.dynamicUpdate.white_list.length > 0 && this.dynamicUpdate.black_list.length > 0) {
            this.$message.error({ message: '动态类型白名单与黑名单不能同时填写，请只保留其中一项~' })
            return
          }
          resolve(true)
        }
        this.cancel = () => { resolve(false); this.dynamicUpdateVisible = false }
      })
      if (!await promise) return
      target.dynamic_update = {
        enabled: this.dynamicUpdate.enabled,
        at_all: target.type === 1 ? Boolean(this.dynamicUpdate.at_all) : false,
        message: this.dynamicUpdate.message,
        white_list: this.dynamicUpdate.white_list.slice(),
        black_list: this.dynamicUpdate.black_list.slice(),
        only_self_origin: Boolean(this.dynamicUpdate.only_self_origin)
      }
      this.dynamicUpdateVisible = false
      this.$message.success({ message: this.isAdd ? '添加成功~' : '修改成功~' })
    },
    deleteDynamicUpdate (target) {
      target.dynamic_update = null
    }
  }
}
</script>

<style>
#config-json-container {
  padding: 0;
}

/* ---------- Push config section ---------- */
.sb-push-heading {
  display: flex;
  justify-content: space-between;
  align-items: flex-start;
  gap: 18px;
  flex-wrap: wrap;
  margin-bottom: 18px;
}
.sb-push-heading-text { min-width: 0; flex: 1 1 360px; }
.sb-push-heading-actions { display: flex; align-items: center; gap: 8px; flex-wrap: wrap; }

.sb-collection-bar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  flex-wrap: wrap;
  margin-bottom: 14px;
}
.sb-collection-tools { display: flex; align-items: center; gap: 8px; flex-wrap: wrap; }
.sb-search { position: relative; width: 260px; max-width: 100%; }
.sb-search > i { position: absolute; left: 11px; top: 50%; transform: translateY(-50%); color: #aeb5bf; font-size: 13px; }
.sb-search > .sb-input { padding-left: 32px; }
.sb-search > .sb-input::-webkit-search-cancel-button { cursor: pointer; }

/* ---------- UP card ---------- */
.sb-up {
  border: 1px solid #e6eaf0;
  border-radius: 14px;
  background: #fff;
  margin-top: 12px;
  overflow: hidden;
  transition: border-color .2s, box-shadow .2s;
}
.sb-up:hover { border-color: #e3dccd; box-shadow: 0 4px 16px #70552a0a; }
.sb-up.is-live { border-color: #f3c9d0; box-shadow: 0 0 0 1px #fbe3e7; }
.sb-up.is-disabled { background: #fcfcfb; }
.sb-up.is-disabled .sb-up-uname, .sb-up.is-disabled .sb-avatar { opacity: .55; }

.sb-up-head {
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 12px 16px;
  background: #fafbfc;
  cursor: pointer;
  flex-wrap: wrap;
}
.sb-up:not(.is-collapsed) > .sb-up-head { border-bottom: 1px solid #edf0f4; }
.sb-caret {
  width: 7px; height: 7px; flex-shrink: 0;
  border-right: 1.5px solid #a0a9b5; border-bottom: 1.5px solid #a0a9b5;
  transform: rotate(45deg) translate(-2px, -1px);
  transition: transform .3s;
  margin: 0 2px;
}
.sb-up.is-collapsed .sb-caret { transform: rotate(-45deg); }

.sb-avatar {
  position: relative;
  display: grid; place-items: center;
  width: 40px; height: 40px; flex-shrink: 0;
  border-radius: 50%;
  background: linear-gradient(135deg, #fde9bd, #f6d6a0);
  color: #8a5a17; font-weight: 600; font-size: 15px;
  overflow: visible;
}
.sb-avatar img { width: 100%; height: 100%; border-radius: 50%; object-fit: cover; display: block; }
.sb-avatar.is-live::after {
  content: ""; position: absolute; inset: -3px; border-radius: 50%;
  border: 2px solid var(--sb-live);
}
.sb-avatar.is-live::before {
  content: ""; position: absolute; right: -1px; bottom: -1px; z-index: 1;
  width: 11px; height: 11px; border-radius: 50%; background: var(--sb-live); border: 2px solid #fff;
}

.sb-up-meta { flex: 1 1 220px; min-width: 0; }
.sb-up-name { display: flex; align-items: center; gap: 8px; flex-wrap: wrap; }
.sb-up-uname { font-size: 15px; font-weight: 600; color: var(--sb-heading); overflow-wrap: anywhere; }
.sb-up-sub { margin-top: 2px; font-size: 12px; color: var(--sb-muted); overflow-wrap: anywhere; }
.sb-up-actions { display: flex; align-items: center; gap: 8px; flex-wrap: wrap; margin-left: auto; cursor: default; }
.sb-up-actions .sb-switch-wrap { margin-right: 4px; }

.sb-up-body { padding: 6px 16px 16px; }
.sb-empty-small { padding: 16px; margin-top: 10px; font-size: 12px; }

/* ---------- Target ---------- */
.sb-target {
  border-left: 2px solid #eadfc9;
  padding: 2px 0 2px 14px;
  margin-top: 12px;
}
.sb-target.is-disabled { border-left-color: #e3e6ea; }
.sb-target.is-disabled .sb-push-list, .sb-target.is-disabled .sb-add-row { opacity: .6; }
.sb-target-head { display: flex; align-items: center; gap: 8px; flex-wrap: wrap; min-height: 34px; }
.sb-target-kind {
  display: inline-flex; align-items: center; padding: 1px 9px; border-radius: 7px;
  font-size: 12px; font-weight: 600;
}
.sb-target-kind.is-group { background: #fff4d9; color: #a87b26; }
.sb-target-kind.is-friend { background: #e8f3ee; color: #3d8566; }
.sb-target-id { font-weight: 600; color: #475163; font-variant-numeric: tabular-nums; }
.sb-target-actions { display: flex; align-items: center; gap: 8px; flex-wrap: wrap; margin-left: auto; }
.sb-target-actions .sb-switch-wrap { margin-right: 4px; }

/* ---------- Push rows ---------- */
.sb-push-list { display: flex; flex-direction: column; gap: 6px; margin-top: 8px; }
.sb-push {
  display: grid;
  grid-template-columns: auto minmax(0, 1fr) auto auto;
  align-items: center;
  gap: 12px;
  padding: 8px 10px 8px 12px;
  border: 1px solid #edf0f4;
  border-radius: 10px;
  background: #fbfcfd;
  transition: background .2s, border-color .2s;
}
.sb-push:hover { background: #fff; border-color: #e6dcc6; }
.sb-push.is-off .sb-push-preview, .sb-push.is-off .sb-push-kind { opacity: .5; }
.sb-push-kind {
  display: inline-flex; align-items: center; gap: 6px;
  font-size: 12px; font-weight: 600; white-space: nowrap; color: #556172;
}
.sb-push-kind::before { content: ""; width: 8px; height: 8px; border-radius: 3px; flex-shrink: 0; }
.sb-push-kind.is-live-on::before { background: #e8a33a; }
.sb-push-kind.is-live-off::before { background: #8d97a6; }
.sb-push-kind.is-report::before { background: #5b9bd5; }
.sb-push-kind.is-dynamic::before { background: #47a07f; }
.sb-push-preview {
  min-width: 0; overflow: hidden; white-space: nowrap; text-overflow: ellipsis;
  font-size: 12px; color: #8b95a3;
}
.sb-push-tags { display: inline-flex; align-items: center; gap: 4px; flex-wrap: wrap; justify-content: flex-end; }
.sb-push-tags:empty { display: none; }
.sb-push-actions { display: inline-flex; align-items: center; gap: 6px; }
.sb-push-actions .sb-switch-wrap { margin-right: 2px; }
.sb-icon-spacer { display: inline-block; width: 28px; }
.sb-push-custom {
  display: block;
  font-size: 12px;
  color: #8f7a58;
  background: #fffbf2;
  border-color: #f3e8d3;
}
.sb-push-custom:hover { background: #fffbf2; border-color: #f3e8d3; }

.sb-add-row { display: flex; align-items: center; gap: 6px; flex-wrap: wrap; margin-top: 8px; }
.sb-add-btn {
  display: inline-flex; align-items: center; gap: 4px;
  padding: 5px 11px; border: 1px dashed #e2cfa5; border-radius: 9px;
  background: #fffdf8; color: #a77a2f; font-size: 12px; font-weight: 500; cursor: pointer;
  transition: background .18s, border-color .18s, color .18s;
}
.sb-add-btn:hover { background: #fff4d9; border-color: #e0b766; border-style: solid; color: #8f5f14; }

.view-text { white-space: pre-wrap; margin: 0; font-size: 13px; line-height: 1.7; }
.view-subtext { margin: 8px 0 0; padding-top: 6px; border-top: 1px solid #ebeef5; color: #909399; font-size: 12px; }
.field-hint { margin-left: 10px; color: #99a1ad; font-size: 12px; }

@media (max-width: 760px) {
  .sb-push { grid-template-columns: minmax(0, 1fr) auto; }
  .sb-push-preview { grid-column: 1 / -1; grid-row: 2; white-space: normal; }
  .sb-push-tags { justify-content: flex-start; }
  .sb-up-actions, .sb-target-actions { margin-left: 0; }
  .sb-search { width: 100%; }
}

/* ---------- Live report dialog (official palette) ---------- */
.starbot-report-dialog {
  width: calc(100% - 32px) !important;
  max-width: 900px;
  margin: 4vh auto 20px !important;
}
.starbot-report-dialog .el-dialog__body {
  max-height: min(65vh, calc(100vh - 180px));
  overflow-y: auto;
  text-align: left;
  padding: 16px 26px;
}
.starbot-report-dialog .report-group { padding: 0; }
.starbot-report-dialog .report-layout {
  display: grid;
  grid-template-columns: 160px minmax(0, 1fr);
  gap: 22px;
  align-items: start;
}
.starbot-report-dialog .report-nav {
  position: sticky;
  top: 0;
  background: #fffdf8;
  border: 1px solid var(--sb-border);
  border-radius: 14px;
  padding: 8px;
}
.starbot-report-dialog .report-nav-button {
  display: flex; align-items: center; justify-content: space-between; gap: 8px;
  width: 100%; min-height: 34px; padding: 6px 12px; margin-bottom: 2px;
  border: none; border-radius: 9px; background: transparent; color: #77818f;
  font: inherit; font-size: 13px; text-align: left; cursor: pointer;
}
.starbot-report-dialog .report-nav-button:hover { background: var(--sb-soft); color: #475163; }
.starbot-report-dialog .report-nav-button.active { background: #fff5df; color: #a47121; font-weight: 600; }
.starbot-report-dialog .report-nav-dot { flex: 0 0 7px; width: 7px; height: 7px; border-radius: 50%; background: var(--sb-good); }
.starbot-report-dialog .report-nav-dot.off { background: #d5dae1; }
.starbot-report-dialog .report-content { min-width: 0; min-height: 352px; }
.starbot-report-dialog .report-mobile-category { display: none; }
.starbot-report-dialog .report-group-header {
  display: flex; justify-content: space-between; align-items: center; gap: 16px;
  margin-bottom: 14px; padding-bottom: 12px; min-height: 32px;
  font-size: 15px; font-weight: 600; color: var(--sb-heading);
  border-bottom: 1px solid var(--sb-line);
}
.starbot-report-dialog .report-group-toggle,
.starbot-report-dialog .report-field-toggle { display: flex; align-items: center; gap: 8px; font-weight: normal; font-size: 12px; color: #8b95a3; }
.starbot-report-dialog .report-fields { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 8px 22px; }
.starbot-report-dialog .report-field {
  display: flex; align-items: center; min-width: 0; margin: 0;
  padding: 4px 4px 4px 12px; border: 1px solid #eef0f3; border-radius: 10px; background: #fbfcfd;
}
.starbot-report-dialog .report-field::before,
.starbot-report-dialog .report-field::after { display: none; }
.starbot-report-dialog .report-field .el-form-item__label {
  flex: 1; float: none; width: auto !important; min-width: 0;
  text-align: left; line-height: 20px; padding: 0 12px 0 0; font-size: 13px;
}
.starbot-report-dialog .report-field .el-form-item__content { flex: 0 0 auto; min-width: 0; margin-left: 0 !important; line-height: 40px; }
.starbot-report-dialog .report-field .el-input-number { width: 132px; }
.starbot-report-dialog .report-sequence-row {
  display: grid; grid-template-columns: minmax(0, 1fr) auto; align-items: center; gap: 12px;
  min-height: 44px; padding: 0 4px; border-bottom: 1px solid #f2f2f2;
}
.starbot-report-dialog .report-sequence-row > span { overflow-wrap: anywhere; color: #475163; }
.starbot-report-dialog .report-sequence-actions,
.starbot-report-dialog .report-sequence-add { display: flex; align-items: center; gap: 8px; }
.starbot-report-dialog .report-sequence-actions .el-button + .el-button { margin-left: 0; }
.starbot-report-dialog .report-sequence-add { margin-top: 14px; }
.starbot-report-dialog .report-sequence-add .el-select { flex: 1; max-width: 260px; min-width: 0; }
.starbot-report-dialog .report-sequence-help { color: #99a1ad; font-size: 12px; line-height: 1.8; margin: 12px 0 0; }

.starbot-full-report-dialog {
  width: calc(100% - 32px) !important;
  max-width: 720px;
  margin: 4vh auto 20px !important;
}
.starbot-full-report-dialog .el-dialog__body { max-height: calc(100vh - 190px); overflow: auto; padding: 16px 26px; }
.starbot-full-report-dialog .full-report-note { color: #99a1ad; font-size: 12px; line-height: 1.8; margin: 0 0 10px; }
.starbot-full-report-dialog .el-image,
.starbot-full-report-dialog .el-image__inner { display: block; width: 100%; height: auto; border-radius: 12px; }

@media (max-width: 780px) {
  .starbot-report-dialog .report-layout { grid-template-columns: minmax(0, 1fr); }
  .starbot-report-dialog .report-nav { display: none; }
  .starbot-report-dialog .report-mobile-category { display: block; margin-bottom: 16px; }
  .starbot-report-dialog .report-mobile-category .el-select { width: 100%; }
  .starbot-report-dialog .report-content { min-height: 0; }
  .starbot-report-dialog .report-fields { grid-template-columns: minmax(0, 1fr); }
}

/* ---------- Fullscreen live report preview ---------- */
.sb-fs-preview {
  position: fixed;
  inset: 0;
  z-index: 9999;
  display: flex;
  flex-direction: column;
  background: #1d222bf2;
  backdrop-filter: blur(4px);
  outline: none;
}
.sb-fs-preview:fullscreen { background: #1d222b; }
.sb-fs-toolbar {
  flex: none;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  flex-wrap: wrap;
  padding: 12px 20px;
  background: #fffdf8;
  border-bottom: 1px solid var(--sb-border);
}
.sb-fs-title { font-size: 15px; font-weight: 600; color: var(--sb-heading); display: flex; align-items: baseline; gap: 10px; flex-wrap: wrap; }
.sb-fs-hint { font-size: 12px; font-weight: 400; color: var(--sb-muted); }
.sb-fs-actions { display: flex; align-items: center; gap: 8px; flex-wrap: wrap; }
.sb-fs-btn {
  display: inline-flex; align-items: center; padding: 6px 13px;
  border: 1px solid #e4e7ec; border-radius: 9px; background: #fff;
  color: #5c6676; font-size: 13px; font-weight: 500; text-decoration: none; cursor: pointer;
}
.sb-fs-btn:hover, .sb-fs-btn.is-active { background: #fff4d9; border-color: #e6c792; color: var(--sb-gold-strong); }
.sb-fs-close { background: linear-gradient(105deg, #f8da85, #ffd37d, #ffc28a); border-color: #f5cc79; color: #694618; font-weight: 600; }
.sb-fs-body {
  flex: 1 1 auto;
  min-height: 0;
  overflow: auto;
  display: flex;
  justify-content: center;
  align-items: flex-start;
  padding: 24px;
}
.sb-fs-body img { display: block; border-radius: 10px; box-shadow: 0 18px 60px #00000055; background: #fff; }
.sb-fs-body.is-width img { width: auto; max-width: min(100%, 1200px); height: auto; }
.sb-fs-body.is-screen { align-items: center; }
.sb-fs-body.is-screen img { max-width: 100%; max-height: 100%; width: auto; height: auto; object-fit: contain; }
.sb-fs-body.is-actual img { max-width: none; width: auto; height: auto; }
.sb-fs-empty { color: #c9ced6; font-size: 14px; margin: auto; }
</style>
