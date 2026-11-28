import { reportPreviewDataImage, reportPreviewModules } from './reportPreviewClient.js'

export function createPluginClient ({ request = globalThis.fetch, getAuthHeader = () => '', onUnauthorized = null } = {}) {
  const send = async (path, { method = 'GET', body, signal } = {}) => {
    const url = new URL('../api/push-config/' + path.replace(/^\/+/, ''), globalThis.location.href)
    const headers = { Accept: 'application/json' }
    const auth = getAuthHeader()
    if (auth) headers.Authorization = auth
    if (body !== undefined) headers['Content-Type'] = 'application/json'

    const response = await request(url.href, {
      method,
      credentials: 'same-origin',
      cache: 'no-store',
      ...(signal ? { signal } : {}),
      headers,
      ...(body !== undefined ? { body: typeof body === 'string' ? body : JSON.stringify(body) } : {})
    })
    let payload = null
    try {
      payload = JSON.parse(await response.text())
    } catch (_) {
      throw Object.assign(new Error('插件接口未返回有效 JSON（状态码 ' + response.status + '）'), { status: response.status })
    }
    if (!response.ok) {
      if (response.status === 401 && typeof onUnauthorized === 'function') {
        onUnauthorized()
      }
      throw Object.assign(new Error((payload && payload.message) || ('请求失败 (' + response.status + ')')), {
        status: response.status,
        data: payload
      })
    }
    return payload
  }

  return {
    state: () => send('state'),
    metadata: () => send('metadata'),
    stage: (users, expectedRevision) => send('draft', { method: 'POST', body: { users, expectedRevision } }),
    validate: users => send('validate', { method: 'POST', body: { users } }),
    apply: (users, expectedRevision) => send('draft/apply', { method: 'POST', body: { users, expectedRevision, clearDraft: true } }),
    revert: () => send('draft/revert', { method: 'POST', body: {} }),
    convert: (raw, options = {}) => send('convert', { method: 'POST', body: { raw, ...options } }),
    v2Status: () => send('v2/status'),
    updateV2Settings: patch => send('v2/settings', { method: 'POST', body: patch }),
    scanV2: () => send('v2/scan', { method: 'POST', body: {} }),
    convertPendingV2: (key, botPlatforms) => send('v2/pending/' + encodeURIComponent(key) + '/convert', { method: 'POST', body: { botPlatforms } }),
    discardPendingV2: key => send('v2/pending/' + encodeURIComponent(key) + '/discard', { method: 'POST', body: {} }),
    user: uid => send('bilibili/user/' + encodeURIComponent(uid)),
    liveStatus: uids => send('live-status', { method: 'POST', body: { uids } }),
    previewReport: (modules, signal, context = {}) =>
      send('live-report/preview', {
        method: 'POST',
        signal,
        body: {
          modules: reportPreviewModules(modules),
          uid: context.uid || '',
          uname: context.uname || '',
          roomId: context.roomId || ''
        }
      }).then(reportPreviewDataImage)
  }
}

export function createPluginNicknameAdapter (client) {
  return {
    async post (path, params) {
      const uids = path.endsWith('Batch')
        ? String(params.uids || '').split(',').map(s => s.trim()).filter(Boolean)
        : [String(params.uid || '').trim()].filter(Boolean)
      const names = {}
      const faces = {}
      // Fetch in small batches of 4 to avoid hammering Bilibili API
      for (let i = 0; i < uids.length; i += 4) {
        const chunk = uids.slice(i, i + 4)
        await Promise.all(chunk.map(async uid => {
          try {
            const raw = await client.user(uid)
            if (raw && raw.found && raw.uname) {
              names[uid] = raw.uname
            }
            if (raw && raw.faceDataUrl) {
              faces[uid] = raw.faceDataUrl
            }
          } catch (_) {}
        }))
      }
      return { data: { code: 0, data: path.endsWith('Batch') ? names : (names[uids[0]] || ''), faces } }
    }
  }
}
