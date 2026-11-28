import { readFile, writeFile, mkdir } from 'node:fs/promises'
import { existsSync } from 'node:fs'
import { createRequire } from 'node:module'
import { dirname, resolve } from 'node:path'
import { fileURLToPath } from 'node:url'

const __dirname = dirname(fileURLToPath(import.meta.url))
const pluginRoot = resolve(__dirname, '..')
const outputHtmlPath = resolve(pluginRoot, 'src/main/resources/push-config-ui/app.html')

// Locate Vue 2.6.14 + Element UI 2.15.14 + vue-template-compiler (frontend/node_modules first)
const localNodeModules = resolve(__dirname, 'node_modules')
const vendorNodeModules = process.env.STARBOT_VENDOR_NODE_MODULES
  || (existsSync(resolve(localNodeModules, 'vue/dist/vue.min.js')) ? localNodeModules : resolve(pluginRoot, '../config-page-v3/node_modules'))

const require = createRequire(resolve(vendorNodeModules, 'vue-template-compiler/package.json'))
const compiler = require(resolve(vendorNodeModules, 'vue-template-compiler'))

const readLocal = rel => readFile(resolve(__dirname, rel), 'utf8')
const readVendor = rel => readFile(resolve(vendorNodeModules, rel), 'utf8')
const inlineScript = code => code.replace(/<\/script/gi, '<\\/script')

export async function buildAppHtml () {
  const [
    sourceEditor,
    sourceApp,
    migration,
    reportPreview,
    reportPreviewClient,
    pluginClient,
    runtime,
    notices,
    theme,
    vue,
    element,
    elementCss
  ] = await Promise.all([
    readLocal('ConfigJson.vue'),
    readLocal('ConfigJsonPluginApp.vue'),
    readLocal('configMigration.js'),
    readLocal('reportPreview.js'),
    readLocal('reportPreviewClient.js'),
    readLocal('pluginClient.js'),
    readLocal('runtime.js'),
    readLocal('notices.css'),
    readLocal('theme.css'),
    readVendor('vue/dist/vue.min.js'),
    readVendor('element-ui/lib/index.js'),
    readVendor('element-ui/lib/theme-chalk/index.css')
  ])

  let offlineCss = elementCss
  for (const match of elementCss.matchAll(/url\(([^)]+)\)/g)) {
    const rawPath = match[1].replace(/["']/g, '').split('?')[0]
    if (rawPath.startsWith('data:')) continue
    const data = await readFile(resolve(vendorNodeModules, 'element-ui/lib/theme-chalk', rawPath))
    const mime = rawPath.endsWith('.woff') ? 'woff' : 'ttf'
    offlineCss = offlineCss.replace(match[0], 'url(data:font/' + mime + ';base64,' + data.toString('base64') + ')')
  }

  const parsedComponents = [sourceEditor, sourceApp].map(text => compiler.parseComponent(text))
  const names = ['ConfigJson', 'ConfigJsonPluginApp']
  const compiledComponents = parsedComponents.map((parsed, idx) => {
    const name = names[idx]
    const compiled = compiler.compile(parsed.template.content)
    if (compiled.errors.length) {
      throw new Error('Template compile error in ' + name + ':\n' + compiled.errors.join('\n'))
    }
    const script = parsed.script.content
      .replace(/^import\s[\s\S]*?from\s+['"][^'"]+['"];?\s*$/gm, '')
      .replace('export default', 'const ' + name + ' =')
    return `${script}\n${name}.render = new Function(${JSON.stringify(compiled.render)});\n${name}.staticRenderFns = ${JSON.stringify(compiled.staticRenderFns)}.map(code => new Function(code));`
  })

  const stripEsm = code => code
    .replace(/^import\s[\s\S]*?from\s+['"][^'"]+['"];?\s*$/gm, '')
    .replace(/^export\s+/gm, '')

  const appScript = `(function () {
    Vue.config.productionTip = false;
    let __authHeader = '';
    window.__setPushAuthHeader = function (token) { __authHeader = token || ''; };
    const { Tip, Special, Warning, Danger } = createNoticeBlocks();
    const SbSwitch = createSbSwitch();
    ${stripEsm(migration)}
    ${stripEsm(reportPreviewClient)}
    ${stripEsm(reportPreview)}
    ${stripEsm(pluginClient)}
    ${stripEsm(runtime)}
    window.__pushPluginClient = createPluginClient({
      getAuthHeader: () => __authHeader,
      onUnauthorized: () => {
        if (window.parent && window.parent !== window) {
          window.parent.postMessage({ type: 'starbot-push-auth-needed' }, window.location.origin);
        }
      }
    });
    ${compiledComponents.join('\n')}
    Vue.prototype.$axios = createPluginNicknameAdapter(window.__pushPluginClient);
    new Vue({ render: h => h(ConfigJsonPluginApp) }).$mount('#app');
  })();`

  const styles = parsedComponents.flatMap(p => p.styles.map(s => s.content)).join('\n')

  return `<!doctype html>
<html lang="zh-CN">
<head>
  <meta charset="utf-8">
  <meta name="viewport" content="width=device-width, initial-scale=1">
  <title>StarBot 推送配置</title>
  <style>${offlineCss}
${theme}
${notices}
${styles}
[v-cloak]{display:none}
</style>
</head>
<body>
  <div id="app" v-cloak></div>
  <script>${inlineScript(vue)}</script>
  <script>${inlineScript(element)}</script>
  <script>${inlineScript(appScript)}</script>
</body>
</html>`
}

if (process.argv[1] && resolve(process.argv[1]) === fileURLToPath(import.meta.url)) {
  const html = await buildAppHtml()
  await mkdir(dirname(outputHtmlPath), { recursive: true })
  await writeFile(outputHtmlPath, html, 'utf8')
  console.log('Built ' + outputHtmlPath + ' (' + Buffer.byteLength(html, 'utf8') + ' bytes)')
}
