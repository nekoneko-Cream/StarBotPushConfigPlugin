# StarBotPushConfigPlugin (StarBot 3.0-beta13)

专为官方 **StarBot 3.0-beta13**（`starbot-core:3.0.0.0`、`starbot-bilibili:1.0.0.0-beta`，Spring Boot `4.2.0`）开发的推送配置可视化管理、原生直播报告全景预览与 StarBot 2.0 自动转换插件。

- **作者**：`Claude opus 5.5+Gemini 4 Neon`
- **协议**：GNU Affero General Public License v3.0 ([LICENSE](LICENSE))

## 核心功能

1. **直接融入官方配置中心 (`/config`)，单一入口、零侵入**
   - 零修改 `StarBotCore.jar`、零外部运行时依赖（无需下载额外 `plugins-lib`）。
   - 直接复用官方 `/config` 登录密码、Bearer 鉴权与 Origin/Host 校验，在官方顶栏注入唯一的 **「推送配置」** 页签。
   - 与官方配置中心一致的暖金风格与整页滚动体验，顶部快捷状态/操作栏常驻固定，同时完整保留直观的 **主播 → 推送目标 → 直接点击添加/编辑四类推送** 交互方式。
2. **主播实时总览与快速筛选**
   - 顶部展示 **在册主播（含停用）**、**正在直播**、**已启用主播** 三项统计，点击卡片即可快速筛选下方主播列表；同时支持按昵称 / UID / 群号 / QQ 搜索与一键折叠。
   - 直播状态优先读取 StarBot 实时直播间连接状态，未连接时回退查询 B 站接口并缓存 60 秒；页签同步显示当前直播人数徽标。
3. **StarBot 2.0 `推送配置.json` 自动检测转换 + 拖拽转换**
   - **无需额外目录、无需备份**：将 StarBot 2.0 的 `推送配置.json` 放入 StarBot 根目录或 `data/` 目录，插件在启动加载数据源前及运行期间自动转换为 3.0-beta13 格式写入 `data/datasource.json`（兼容自定义路径）并删除原 2.0 文件，由 StarBot 官方自动热重载。
   - 页面内置开关控制是否自动检测 `推送配置.json` 及旧版 `data/datasource.json`（含 2.0 格式与早期 3.0 `event` 字段格式），并支持**直接拖拽文件到页面自动转换载入**。
   - 2.0 群推送中的 `{atall}` 自动转为原生 `at_all: true` 开关并清理消息开头多余 `{atall}\n`；多机器人 2.0 配置自动弹窗提示填写各机器人发送平台映射。
4. **完整适配 StarBot 3.0-beta13 推送规则与原生直播报告全景预览**
   - 适配 `String` 类型长 UID / 群号（无损保留 16 位长 UID）、动态发现已注册发送平台与事件处理器，与 `beta13` `StarBotPluginPreparation` 运行库校验完全对齐（零额外依赖下载）。
   - 支持开播推送（`at_all`、`message`、`reconnect_message`）、下播推送（`at_all`、`message`）、直播报告（全部 8 组 48 项设置，包含大航海开通类型按月/按人数分布图，自动清理 beta10 已移除的点赞/分享字段）、动态推送（`at_all`、`message`、`only_self_origin`、10 种动态类型白名单/黑名单），并无损保留自定义处理器。
   - **原生直播报告预览与全屏全景总览**：直接调用已安装的 `BilibiliLiveReportPainter` 渲染真实 PNG 预览；点击「全屏预览」可进入整屏 **全景总览**（智能按空白缝隙分栏并排展示整份长报告，一屏看清全部模块），并支持切换「整张长图」「逐段细看」、浏览器全屏与图片下载。

## 安装与使用

1. 从 [Releases](https://github.com/nekoneko-Cream/StarBotPushConfigPlugin/releases) 下载 `starbot-push-config-plugin-1.0.4.jar`，放入 StarBot 3.0-beta13 的 `plugins/` 目录（升级前请先删除旧版本 JAR，避免重复加载）。
2. 重启 StarBot，打开官方配置中心（默认 `http://127.0.0.1:7827/config`），登录后点击顶部 **「推送配置」** 即可使用（若浏览器缓存旧页请 `Ctrl+F5` 刷新）。
3. 如需从 StarBot 2.0 迁移：
   - 直接将 2.0 的 `推送配置.json` 放入 StarBot 根目录或 `data/` 目录即可自动转换写入 `data/datasource.json` 并生效；
   - 或在「推送配置」页面直接把 `推送配置.json` 拖入转换区查看后再点击「保存并应用」。

## 更新日志

### v1.0.4
- 适配：**StarBot 3.0-beta13** 全量适配：升级构建至 Spring Boot `4.2.0` 并对齐 `beta13` 核心运行库（`dependency.json` 0 缺失依赖、0 版本冲突，零额外 `plugins-lib` 下载）。
- 适配：默认数据源路径同步更新为 `data/datasource.json`；2.0 自动检测同时支持将 `推送配置.json` 放在 StarBot 根目录或 `data/` 目录，并自动创建缺失的 `data/` 目录确保监听生效。
- 优化：保留升级前的 2.0 自动转换开关设置（自动兼容读取旧版根目录 `.push-config-editor/v2-settings.json`）；前端状态栏与提示动态显示实际数据源路径；点击 `beta13` 禁用态插件页签时不再误关闭「推送配置」页签；占位符提示补充 `{face=表情ID}`。

### v1.0.3
- 修复：在自动转换设为「合并（`merge`）」模式时，若现有 `datasource.json` 转换失败、语法损坏或仍为未转换的 2.0 格式，原实现会静默按空配置处理，进而覆盖现有 `datasource.json` 并删除导入源文件的问题。现在会严格中止合并，完整保留现有 `datasource.json` 与导入源文件。
- 优化：根目录合并写回与原地升级均增加 SHA-256 revision 并发校验；当 `datasource.json` 修复或完成待映射转换后，先前保留的导入源文件会自动重试合并。
- 修复：前端点击「立即检测」或保存 2.0 设置遇到检测/转换错误时，明确弹出错误详情而非提示未检测到文件。

### v1.0.2
- 修复：导入、拖拽或自动检测早期 StarBot 3.0 使用旧版 `event` 字段的 `datasource.json` 时提示 `消息 handler 不能为空`、无法转换的问题。
- 新增：前后端同步支持自动将旧版 3.0 的 `event` 字段（如 `BilibiliLiveOnEvent` / `BilibiliLiveOffEvent` / `BilibiliDynamicUpdateEvent` 以及已注册自定义处理器声明的事件类型）无损升级为 3.0-beta12 的 `handler` 字段，并支持根目录原地自动升级。
- 优化：保留原有内联 `{at=all}`、`{time}`、16 位长 UID 及自定义参数，并在消息已含 `{at=all}` 时避免悬浮预览重复显示 `[@全体成员]`。

### v1.0.1
- 修复：打开编辑弹窗（编辑主播、推送目标、开播/下播/动态推送、直播报告等）时，鼠标滚轮会连带滚动整个配置页面的问题；弹窗打开期间外层页面滚动会被锁定，滚轮只作用于鼠标所在区域。
- 修复：动态推送「动态类型白名单 / 黑名单」下拉列表可能弹出到屏幕可视范围之外、无法滚动选择的问题；现在下拉列表会在可见区域内自动向上或向下展开，并可独立滚动。
- 优化：弹窗上下留白与滚动条样式，与官方配置中心保持一致。

### v1.0.0
- 首个正式版本。

## 从源码构建

### 构建插件 JAR（无需 Node）

已预编译好的前端单页位于 `src/main/resources/push-config-ui/app.html`，直接使用 JDK 17+ 与 Maven 打包即可：

```bash
mvn -B clean package
```

产物位于 `target/starbot-push-config-plugin-1.0.4.jar`。

### 重新编译前端页面（可选，需 Node 18+）

```bash
cd frontend
npm install
node build-app.mjs
node verify.mjs
```
