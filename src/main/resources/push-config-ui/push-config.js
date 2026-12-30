'use strict';
(() => {
    // Capture Config Center's in-memory Bearer token when official app.js logs in (never persisted to storage).
    // Handles string, URL instances (used by official app.js: fetch(new URL(...))), and Request objects.
    let authHeader = '';
    let pendingLoginPassword = '';
    const originalFetch = window.fetch.bind(window);

    function extractFetchUrl(input) {
        if (typeof input === 'string') return input;
        if (input instanceof URL) return input.href;
        if (input && typeof input.href === 'string') return input.href;
        if (input && typeof input.url === 'string') return input.url;
        return String(input || '');
    }

    function extractAuthHeader(input, init) {
        const sources = [init && init.headers, input && typeof input === 'object' ? input.headers : null];
        for (const headers of sources) {
            if (!headers) continue;
            if (typeof Headers !== 'undefined' && headers instanceof Headers) {
                const v = headers.get('Authorization') || headers.get('authorization');
                if (v) return v;
            } else if (Array.isArray(headers)) {
                const entry = headers.find(([k]) => String(k).toLowerCase() === 'authorization');
                if (entry && entry[1]) return String(entry[1]);
            } else if (typeof headers === 'object') {
                const v = headers.Authorization || headers.authorization;
                if (v) return String(v);
            }
        }
        return '';
    }

    window.fetch = async (input, init) => {
        let candidateAuth = '';
        let sameOriginApi = false;
        try {
            const rawUrl = extractFetchUrl(input);
            const url = new URL(rawUrl, document.baseURI);
            sameOriginApi = url.origin === window.location.origin && url.pathname.includes('/config/api/');
            if (sameOriginApi) {
                candidateAuth = extractAuthHeader(input, init);
            }
        } catch {
            // ignore URL parse errors
        }
        const response = await originalFetch(input, init);
        if (sameOriginApi && response.ok && candidateAuth.startsWith('Bearer ')) {
            const changed = authHeader !== candidateAuth;
            authHeader = candidateAuth;
            pendingLoginPassword = '';
            if (changed) {
                postToFrame({ type: 'starbot-push-auth', authHeader });
            }
        }
        return response;
    };

    const TOOLBAR_ACTIONS = [
        { action: 'reload', label: '读取配置' },
        { action: 'raw', label: '编辑 JSON' },
        { action: 'validate', label: '校验配置' },
        { action: 'draft', label: '保存草稿' },
        { action: 'discard', label: '放弃草稿', extra: 'starbot-delete', hidden: true },
        { action: 'apply', label: '保存并应用', extra: 'starbot-primary' }
    ];

    let active = false;
    let tabButton = null;
    let layoutEl = null;
    let stickyEl = null;
    let frameEl = null;
    let frameReady = false;
    let loginHookAttached = false;
    let viewportRaf = 0;
    let toolbarState = { state: 'pending', text: '正在连接 StarBot 配置管理接口…', busy: true, loaded: false, needsReload: false, canDiscard: false };

    // ---------- Page scroll lock (while dialogs / fullscreen preview are open) ----------
    // The editor iframe has no own scrollbar, so wheel events inside dialogs/dropdowns would otherwise
    // chain to the official page and scroll everything behind the dialog.
    const scrollLocks = new Set();

    function setScrollLock(reason, on) {
        if (on) scrollLocks.add(reason); else scrollLocks.delete(reason);
        const html = document.documentElement;
        if (scrollLocks.size > 0) {
            if (!html.dataset.pcScrollLocked) {
                const gap = window.innerWidth - html.clientWidth;
                html.dataset.pcScrollLocked = 'true';
                html.style.overflow = 'hidden';
                if (gap > 0) document.body.style.paddingRight = gap + 'px';
            }
        } else if (html.dataset.pcScrollLocked) {
            delete html.dataset.pcScrollLocked;
            html.style.overflow = '';
            document.body.style.paddingRight = '';
        }
    }

    // ---------- Top-window Fullscreen Live Report Overview Lightbox ----------
    const fsState = {
        el: null,
        open: false,
        url: '',
        title: '直播报告全屏预览',
        pending: false,
        mode: 'overview', // 'overview' | 'whole' | 'detail'
        zoom: 100,
        img: null,
        imgUrl: '',
        pendingDetailScrollRatio: null
    };

    function findCleanSplitY(ctx, width, height, targetY, minY, maxY) {
        const searchHalf = Math.min(180, Math.floor((maxY - minY) * 0.4));
        const y0 = Math.max(minY, targetY - searchHalf);
        const y1 = Math.min(maxY, targetY + searchHalf);
        if (y1 <= y0) return targetY;
        const bandH = y1 - y0 + 1;
        let data;
        try {
            data = ctx.getImageData(0, y0, width, bandH).data;
        } catch {
            return targetY;
        }
        const scores = new Float64Array(bandH);
        const stepX = Math.max(1, Math.floor(width / 160));
        for (let row = 0; row < bandH; row++) {
            const base = row * width * 4;
            let sumL = 0;
            let sumL2 = 0;
            let nonLight = 0;
            let count = 0;
            for (let x = 0; x < width; x += stepX) {
                const idx = base + x * 4;
                const r = data[idx];
                const g = data[idx + 1];
                const b = data[idx + 2];
                const lum = 0.299 * r + 0.587 * g + 0.114 * b;
                sumL += lum;
                sumL2 += lum * lum;
                if (lum < 236 || Math.abs(r - g) > 14 || Math.abs(g - b) > 14) {
                    nonLight++;
                }
                count++;
            }
            const mean = sumL / count;
            const variance = Math.max(0, sumL2 / count - mean * mean);
            const distPenalty = Math.abs((y0 + row) - targetY) * 0.04;
            scores[row] = (nonLight / count) * 400 + Math.sqrt(variance) * 3 + distPenalty;
        }
        // Prefer a 5-row smooth uniform gap over an isolated single blank pixel row
        let bestY = targetY;
        let bestScore = Infinity;
        for (let row = 2; row < bandH - 2; row++) {
            const smooth = (scores[row - 2] + scores[row - 1] + scores[row] + scores[row + 1] + scores[row + 2]) / 5;
            if (smooth < bestScore) {
                bestScore = smooth;
                bestY = y0 + row;
            }
        }
        return bestY;
    }

    function computeOverviewSlices(img, stageW, stageH) {
        const w = img.naturalWidth;
        const h = img.naturalHeight;
        if (!w || !h) return [{ y: 0, h: 1 }];
        // Short report fits cleanly in 1 column
        if (h / w <= 1.8) return [{ y: 0, h }];

        const maxCols = Math.min(6, Math.max(2, Math.floor(stageW / 240)));
        let bestCols = 2;
        let bestScale = 0;
        for (let c = 1; c <= maxCols; c++) {
            const gapTotal = (c - 1) * 12;
            const colAvailW = Math.max(120, (stageW - gapTotal) / c - 12);
            const colAvailH = Math.max(160, stageH - 38);
            const sliceH = h / c;
            const scale = Math.min(colAvailW / w, colAvailH / sliceH);
            if (scale > bestScale) {
                bestScale = scale;
                bestCols = c;
            }
        }
        if (bestCols <= 1) return [{ y: 0, h }];

        const off = document.createElement('canvas');
        off.width = w;
        off.height = h;
        const ctx = off.getContext('2d', { willReadFrequently: true });
        ctx.drawImage(img, 0, 0);

        const cuts = [0];
        for (let i = 1; i < bestCols; i++) {
            const targetY = Math.round((h * i) / bestCols);
            const prevY = cuts[i - 1] + Math.round(h * 0.12);
            const nextLimit = h - Math.round(h * 0.12 * (bestCols - i));
            cuts.push(findCleanSplitY(ctx, w, h, targetY, prevY, nextLimit));
        }
        cuts.push(h);

        const slices = [];
        for (let i = 0; i < bestCols; i++) {
            const y = cuts[i];
            const sliceH = Math.max(1, cuts[i + 1] - y);
            slices.push({ y, h: sliceH });
        }
        return slices;
    }

    function ensureFsLightbox() {
        if (fsState.el) return fsState.el;
        const el = document.createElement('div');
        el.id = 'starbot-push-fs-lightbox';
        el.hidden = true;
        el.tabIndex = -1;
        el.setAttribute('role', 'dialog');
        el.setAttribute('aria-modal', 'true');
        el.setAttribute('aria-label', '直播报告全屏预览');
        el.innerHTML =
            '<div class="pc-fs-top">'
            + '  <div class="pc-fs-title-wrap">'
            + '    <span class="pc-fs-title">直播报告全屏预览</span>'
            + '    <span class="pc-fs-meta"></span>'
            + '  </div>'
            + '  <div class="pc-fs-controls">'
            + '    <div class="pc-fs-seg" role="group" aria-label="预览视图">'
            + '      <button type="button" data-fs-mode="overview" aria-pressed="true">全景总览</button>'
            + '      <button type="button" data-fs-mode="whole" aria-pressed="false">整张长图</button>'
            + '      <button type="button" data-fs-mode="detail" aria-pressed="false">逐段细看</button>'
            + '    </div>'
            + '    <div class="pc-fs-zoom" hidden>'
            + '      <button type="button" class="starbot-button starbot-small" data-fs-zoom="-15">－</button>'
            + '      <span class="pc-fs-zoom-val">100%</span>'
            + '      <button type="button" class="starbot-button starbot-small" data-fs-zoom="15">＋</button>'
            + '    </div>'
            + '    <button type="button" class="starbot-button starbot-small" data-fs-action="native-fs">浏览器全屏</button>'
            + '    <a class="starbot-button starbot-small" data-fs-action="download" download="live-report-preview.png">下载图片</a>'
            + '    <button type="button" class="starbot-button starbot-small starbot-primary" data-fs-action="close">退出预览（Esc）</button>'
            + '  </div>'
            + '</div>'
            + '<div class="pc-fs-stage mode-overview"></div>';

        el.addEventListener('click', event => {
            const modeBtn = event.target.closest('[data-fs-mode]');
            if (modeBtn) {
                fsState.mode = modeBtn.dataset.fsMode;
                fsState.pendingDetailScrollRatio = null;
                renderFsLightbox();
                return;
            }
            const zoomBtn = event.target.closest('[data-fs-zoom]');
            if (zoomBtn) {
                fsState.zoom = Math.max(40, Math.min(200, fsState.zoom + Number(zoomBtn.dataset.fsZoom)));
                renderFsLightbox();
                return;
            }
            const actBtn = event.target.closest('[data-fs-action]');
            if (actBtn) {
                const act = actBtn.dataset.fsAction;
                if (act === 'close') closeFsLightbox();
                else if (act === 'native-fs') {
                    if (document.fullscreenElement === el) {
                        document.exitFullscreen().catch(() => {});
                    } else if (el.requestFullscreen) {
                        el.requestFullscreen().catch(() => {});
                    }
                }
                return;
            }
            if (event.target.classList.contains('pc-fs-stage')) {
                closeFsLightbox();
            }
        });

        el.addEventListener('keydown', event => {
            if (event.key === 'Escape') {
                event.preventDefault();
                event.stopPropagation();
                closeFsLightbox();
            }
        });

        document.body.appendChild(el);
        fsState.el = el;
        return el;
    }

    function renderFsLightbox() {
        const el = ensureFsLightbox();
        if (!fsState.open) return;

        el.querySelector('.pc-fs-title').textContent = fsState.title || '直播报告全屏预览';
        const dl = el.querySelector('[data-fs-action="download"]');
        if (dl) dl.href = fsState.url || '#';

        el.querySelectorAll('[data-fs-mode]').forEach(btn => {
            btn.setAttribute('aria-pressed', String(btn.dataset.fsMode === fsState.mode));
        });
        const zoomWrap = el.querySelector('.pc-fs-zoom');
        if (zoomWrap) {
            zoomWrap.hidden = fsState.mode !== 'detail';
            const zv = zoomWrap.querySelector('.pc-fs-zoom-val');
            if (zv) zv.textContent = fsState.zoom + '%';
        }

        const metaEl = el.querySelector('.pc-fs-meta');
        const stage = el.querySelector('.pc-fs-stage');
        stage.className = 'pc-fs-stage mode-' + fsState.mode;
        stage.innerHTML = '';

        if (!fsState.url) {
            metaEl.textContent = fsState.pending ? '正在生成报告预览…' : '';
            stage.innerHTML = '<p class="pc-fs-empty">正在生成直播报告…</p>';
            return;
        }

        const drawLoaded = img => {
            if (!fsState.open || fsState.imgUrl !== fsState.url) return;
            const w = img.naturalWidth;
            const h = img.naturalHeight;
            if (fsState.mode === 'overview') {
                const rect = stage.getBoundingClientRect();
                const stageW = Math.max(320, rect.width - 36);
                const stageH = Math.max(240, rect.height - 28);
                const slices = computeOverviewSlices(img, stageW, stageH);
                metaEl.textContent = (fsState.pending ? '正在更新… · ' : '')
                    + w + '×' + h + ' · 共分 ' + slices.length + ' 栏完整总览（点击任意栏可放大细看）';

                const grid = document.createElement('div');
                grid.className = 'pc-fs-grid';
                slices.forEach((slice, idx) => {
                    const col = document.createElement('div');
                    col.className = 'pc-fs-col';
                    col.title = '点击切换到「逐段细看」并定位到此处';
                    const head = document.createElement('div');
                    head.className = 'pc-fs-col-head';
                    head.innerHTML = '<span>第 ' + (idx + 1) + ' / ' + slices.length + ' 段</span><span>' + Math.round((slice.y / h) * 100) + '%</span>';
                    const canvas = document.createElement('canvas');
                    canvas.width = w;
                    canvas.height = slice.h;
                    canvas.getContext('2d').drawImage(img, 0, slice.y, w, slice.h, 0, 0, w, slice.h);
                    col.appendChild(head);
                    col.appendChild(canvas);
                    col.addEventListener('click', () => {
                        fsState.mode = 'detail';
                        fsState.pendingDetailScrollRatio = slice.y / h;
                        renderFsLightbox();
                    });
                    grid.appendChild(col);
                });
                stage.appendChild(grid);
            } else if (fsState.mode === 'whole') {
                metaEl.textContent = (fsState.pending ? '正在更新… · ' : '')
                    + w + '×' + h + ' · 整张长图一屏缩览（点击切换到逐段细看）';
                const imgEl = document.createElement('img');
                imgEl.src = fsState.url;
                imgEl.alt = '直播报告整张长图预览';
                imgEl.addEventListener('click', () => {
                    fsState.mode = 'detail';
                    fsState.pendingDetailScrollRatio = 0;
                    renderFsLightbox();
                });
                stage.appendChild(imgEl);
            } else {
                metaEl.textContent = (fsState.pending ? '正在更新… · ' : '')
                    + w + '×' + h + ' · 逐段细看（缩放 ' + fsState.zoom + '%）';
                const imgEl = document.createElement('img');
                imgEl.src = fsState.url;
                imgEl.alt = '直播报告逐段细看';
                imgEl.style.width = Math.round(w * (fsState.zoom / 100)) + 'px';
                stage.appendChild(imgEl);
                if (fsState.pendingDetailScrollRatio != null) {
                    const ratio = fsState.pendingDetailScrollRatio;
                    fsState.pendingDetailScrollRatio = null;
                    requestAnimationFrame(() => {
                        stage.scrollTop = Math.max(0, Math.round(imgEl.getBoundingClientRect().height * ratio) - 24);
                    });
                }
            }
        };

        if (fsState.img && fsState.imgUrl === fsState.url && fsState.img.complete && fsState.img.naturalWidth > 0) {
            drawLoaded(fsState.img);
        } else {
            metaEl.textContent = '正在加载报告图像…';
            const img = new Image();
            fsState.img = img;
            fsState.imgUrl = fsState.url;
            img.onload = () => drawLoaded(img);
            img.onerror = () => { stage.innerHTML = '<p class="pc-fs-empty">预览图加载失败</p>'; };
            img.src = fsState.url;
        }
    }

    function openFsLightbox(msg) {
        const el = ensureFsLightbox();
        fsState.open = true;
        fsState.url = msg.url || '';
        fsState.title = msg.title || '直播报告全屏预览';
        fsState.pending = Boolean(msg.pending);
        fsState.mode = 'overview';
        fsState.zoom = 100;
        el.hidden = false;
        setScrollLock('preview', true);
        requestAnimationFrame(() => {
            renderFsLightbox();
            el.focus();
        });
    }

    function closeFsLightbox() {
        if (!fsState.open) return;
        fsState.open = false;
        if (fsState.el) fsState.el.hidden = true;
        setScrollLock('preview', false);
        if (document.fullscreenElement && document.exitFullscreen) {
            document.exitFullscreen().catch(() => {});
        }
        postToFrame({ type: 'starbot-push-preview-closed' });
    }

    function getEffectiveAuth() {
        if (!authHeader && pendingLoginPassword) {
            const root = document.getElementById('starbot-config-center');
            if (root && !root.hidden) {
                authHeader = 'Bearer ' + pendingLoginPassword;
                pendingLoginPassword = '';
            }
        }
        return authHeader;
    }

    function postToFrame(message) {
        if (!frameEl || !frameEl.contentWindow) return;
        try {
            frameEl.contentWindow.postMessage(message, window.location.origin);
        } catch {
            // iframe may not be navigated yet
        }
    }

    function syncTabHighlight(selectedTab) {
        const nav = document.getElementById('starbot-tabs');
        if (!nav || !selectedTab) return;
        const highlight = nav.querySelector('.starbot-tab-highlight');
        if (!highlight || !selectedTab.offsetWidth) return;
        highlight.style.transform = 'translate(' + selectedTab.offsetLeft + 'px,' + selectedTab.offsetTop + 'px)';
        highlight.style.width = selectedTab.offsetWidth + 'px';
        highlight.style.height = selectedTab.offsetHeight + 'px';
        highlight.hidden = false;
        highlight.dataset.active = selectedTab.dataset.tab || 'push-config';
    }

    // Tell the auto-height iframe which part of it is currently visible in the browser window,
    // so its dialogs / messages / fullscreen preview are positioned inside the visible area.
    function sendViewport() {
        viewportRaf = 0;
        if (!active || !frameEl || !frameReady) return;
        if (modalMode) {
            postToFrame({ type: 'starbot-push-viewport', top: 0, height: modalMode.height });
            return;
        }
        const rect = frameEl.getBoundingClientRect();
        const stickyBottom = stickyEl ? Math.max(0, stickyEl.getBoundingClientRect().bottom) : 0;
        const top = Math.max(0, stickyBottom - rect.top);
        const bottom = Math.min(rect.height, window.innerHeight - rect.top);
        const height = Math.max(240, Math.floor(bottom - top));
        postToFrame({ type: 'starbot-push-viewport', top: Math.floor(top), height });
    }

    // While a dialog is open the iframe is shrunk to exactly the visible part of the window (and scrolled
    // to the same content offset, so nothing visually moves). Its own viewport then equals the visible area,
    // so Element dialogs, dropdown lists and popovers position / flip / scroll natively inside the screen.
    let modalMode = null;
    let contentHeight = 900;

    function enterModalMode() {
        if (modalMode || !frameEl || !active) return;
        const rect = frameEl.getBoundingClientRect();
        const stickyBottom = stickyEl ? Math.max(0, stickyEl.getBoundingClientRect().bottom) : 0;
        const visTop = Math.max(rect.top, stickyBottom);
        const visBottom = Math.min(rect.bottom, window.innerHeight);
        const offset = Math.max(0, Math.round(visTop - rect.top));
        const height = Math.max(240, Math.round(visBottom - visTop));
        modalMode = { offset, height };
        frameEl.style.marginTop = offset + 'px';
        frameEl.style.height = height + 'px';
        frameEl.style.marginBottom = Math.max(0, contentHeight - offset - height) + 'px';
        postToFrame({ type: 'starbot-push-modal-mode', on: true, offset, height });
    }

    function exitModalMode() {
        if (!modalMode || !frameEl) return;
        modalMode = null;
        frameEl.style.marginTop = '';
        frameEl.style.marginBottom = '';
        frameEl.style.height = contentHeight + 'px';
        postToFrame({ type: 'starbot-push-modal-mode', on: false });
        scheduleViewport();
    }

    function scheduleViewport() {
        if (!viewportRaf) viewportRaf = requestAnimationFrame(sendViewport);
    }

    function renderToolbar() {
        if (!stickyEl) return;
        const dot = stickyEl.querySelector('.pc-status-dot');
        const text = stickyEl.querySelector('.pc-status-text');
        if (dot) dot.dataset.state = toolbarState.state || 'pending';
        if (text) text.textContent = toolbarState.text || '';
        stickyEl.querySelectorAll('[data-pc-action]').forEach(btn => {
            const action = btn.dataset.pcAction;
            let disabled = Boolean(toolbarState.busy);
            if (action === 'validate' || action === 'draft' || action === 'apply') {
                disabled = disabled || !toolbarState.loaded || Boolean(toolbarState.needsReload);
            }
            if (action === 'discard') {
                btn.hidden = !toolbarState.canDiscard;
                disabled = disabled || !toolbarState.loaded;
            }
            btn.disabled = disabled;
        });
    }

    function updateTabBadge(info) {
        if (!tabButton || !info) return;
        let badge = tabButton.querySelector('.pc-tab-badge');
        const errCount = Number(info.errorCount || 0);
        const pendingCount = Number(info.pendingCount || 0);
        const liveCount = Number(info.liveCount || 0);
        const showDraft = Boolean(info.dirty || info.hasDraft);
        let text = '';
        let kind = '';
        if (errCount > 0) { text = String(errCount); kind = 'is-alert'; }
        else if (pendingCount > 0) { text = '待映射 ' + pendingCount; kind = 'is-alert'; }
        else if (showDraft) { text = '草稿'; }
        else if (liveCount > 0) { text = liveCount + ' 直播中'; kind = 'is-live'; }
        if (text) {
            if (!badge) {
                badge = document.createElement('span');
                badge.className = 'pc-tab-badge';
                tabButton.appendChild(badge);
            }
            badge.textContent = text;
            badge.classList.toggle('is-alert', kind === 'is-alert');
            badge.classList.toggle('is-live', kind === 'is-live');
        } else if (badge) {
            badge.remove();
        }
        if (active) syncTabHighlight(tabButton);
    }

    function ensureLoginHook() {
        if (loginHookAttached) return;
        const form = document.getElementById('starbot-login-form');
        if (!form) return;
        loginHookAttached = true;
        form.addEventListener('submit', () => {
            const tokenInput = document.getElementById('starbot-token');
            if (tokenInput && tokenInput.value) {
                pendingLoginPassword = tokenInput.value;
            }
        }, true);
    }

    function activatePushTab() {
        const root = document.getElementById('starbot-config-center');
        const tabs = document.getElementById('starbot-tabs');
        if (!root || !tabs || !tabButton || !layoutEl || !frameEl) return;

        active = true;
        tabs.querySelectorAll('.starbot-tab').forEach(btn => {
            const isOurs = btn === tabButton;
            btn.classList.toggle('is-active', isOurs);
            btn.setAttribute('aria-selected', isOurs ? 'true' : 'false');
        });
        syncTabHighlight(tabButton);

        const officialLayout = root.querySelector('.starbot-layout');
        const officialActions = root.querySelector('.starbot-actions');
        const officialDesc = document.getElementById('starbot-tab-description');
        if (officialLayout) officialLayout.hidden = true;
        if (officialActions) officialActions.hidden = true;
        if (officialDesc) officialDesc.hidden = true;

        layoutEl.hidden = false;
        renderToolbar();

        const token = getEffectiveAuth();
        if (!frameEl.dataset.loaded) {
            frameEl.dataset.loaded = 'true';
            frameEl.src = 'push-config-app/';
        } else if (frameReady) {
            if (token) {
                postToFrame({ type: 'starbot-push-auth', authHeader: token });
            }
            postToFrame({ type: 'starbot-push-activated' });
            scheduleViewport();
        }
    }

    function deactivatePushTab() {
        if (!active) return;
        exitModalMode();
        active = false;
        setScrollLock('modal', false);
        postToFrame({ type: 'starbot-push-deactivated' });
        const root = document.getElementById('starbot-config-center');
        if (tabButton) {
            tabButton.classList.remove('is-active');
            tabButton.setAttribute('aria-selected', 'false');
        }
        if (layoutEl) layoutEl.hidden = true;
        if (root) {
            const officialLayout = root.querySelector('.starbot-layout');
            const officialActions = root.querySelector('.starbot-actions');
            const officialDesc = document.getElementById('starbot-tab-description');
            if (officialLayout) officialLayout.hidden = false;
            if (officialActions) officialActions.hidden = false;
            if (officialDesc) officialDesc.hidden = false;
        }
    }

    function buildSticky() {
        const el = document.createElement('div');
        el.className = 'pc-sticky';
        const bar = document.createElement('div');
        bar.className = 'pc-toolbar';
        bar.innerHTML = '<div class="pc-status" role="status"><span class="pc-status-dot" data-state="pending"></span>'
            + '<span class="pc-status-text"></span></div><div class="pc-actions"></div>';
        const actions = bar.querySelector('.pc-actions');
        TOOLBAR_ACTIONS.forEach(def => {
            const btn = document.createElement('button');
            btn.type = 'button';
            btn.className = 'starbot-button' + (def.extra ? ' ' + def.extra : '');
            btn.dataset.pcAction = def.action;
            btn.textContent = def.label;
            if (def.hidden) btn.hidden = true;
            btn.addEventListener('click', () => postToFrame({ type: 'starbot-push-action', action: def.action }));
            actions.appendChild(btn);
        });
        el.appendChild(bar);
        return el;
    }

    function ensureMounted() {
        ensureLoginHook();
        const root = document.getElementById('starbot-config-center');
        const tabs = document.getElementById('starbot-tabs');
        if (!root) return;

        if (root.hidden) {
            // Logged out: clear in-memory credentials and reset iframe
            if (authHeader) authHeader = '';
            if (frameEl && frameEl.dataset.loaded) {
                frameEl.src = 'about:blank';
                delete frameEl.dataset.loaded;
                frameReady = false;
            }
            deactivatePushTab();
            return;
        }

        if (!tabs || !tabs.querySelector('[data-tab]')) {
            return;
        }
        getEffectiveAuth();

        if (document.getElementById('starbot-tab-push-config')) {
            return;
        }

        tabButton = document.createElement('button');
        tabButton.type = 'button';
        tabButton.id = 'starbot-tab-push-config';
        tabButton.className = 'starbot-tab cursor-interaction';
        tabButton.setAttribute('role', 'tab');
        tabButton.setAttribute('aria-selected', 'false');
        tabButton.dataset.pushConfigTab = 'true';
        tabButton.innerHTML =
            '<svg class="starbot-icon" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.6" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">'
            + '<path d="M18 8a6 6 0 0 0-12 0c0 7-3 9-3 9h18s-3-2-3-9"/>'
            + '<path d="M13.73 21a2 2 0 0 1-3.46 0"/>'
            + '</svg> 推送配置';

        const coreTab = tabs.querySelector('[data-tab="core"]');
        if (coreTab && coreTab.nextSibling) {
            tabs.insertBefore(tabButton, coreTab.nextSibling);
        } else {
            tabs.appendChild(tabButton);
        }

        layoutEl = document.createElement('div');
        layoutEl.id = 'starbot-push-layout';
        layoutEl.className = 'pc-host-layout';
        layoutEl.hidden = true;

        stickyEl = buildSticky();
        layoutEl.appendChild(stickyEl);

        frameEl = document.createElement('iframe');
        frameEl.id = 'starbot-push-frame';
        frameEl.className = 'pc-host-frame';
        frameEl.title = 'StarBot 推送配置编辑器';
        frameEl.setAttribute('scrolling', 'no');
        frameEl.setAttribute('allowtransparency', 'true');
        frameEl.setAttribute('allowfullscreen', 'true');
        frameEl.setAttribute('allow', 'fullscreen');
        frameEl.style.height = '900px';
        layoutEl.appendChild(frameEl);

        const officialLayout = root.querySelector('.starbot-layout');
        if (officialLayout) {
            officialLayout.after(layoutEl);
        } else {
            root.appendChild(layoutEl);
        }

        tabButton.addEventListener('click', () => activatePushTab());
        tabs.addEventListener('click', event => {
            const btn = event.target.closest('.starbot-tab');
            if (!btn || btn === tabButton || btn.disabled) return;
            deactivatePushTab();
        }, true);
    }

    window.addEventListener('message', event => {
        if (event.origin !== window.location.origin) return;
        if (!frameEl || event.source !== frameEl.contentWindow) return;
        const msg = event.data;
        if (!msg || typeof msg !== 'object') return;
        if (msg.type === 'starbot-push-ready') {
            frameReady = true;
            exitModalMode();
            setScrollLock('modal', false);
            postToFrame({ type: 'starbot-push-auth', authHeader: getEffectiveAuth() });
            postToFrame({ type: 'starbot-push-embedded' });
            if (active) {
                postToFrame({ type: 'starbot-push-activated' });
            }
            scheduleViewport();
        } else if (msg.type === 'starbot-push-badge') {
            updateTabBadge(msg);
        } else if (msg.type === 'starbot-push-toolbar') {
            toolbarState = msg;
            renderToolbar();
        } else if (msg.type === 'starbot-push-height') {
            const h = Math.max(400, Math.ceil(Number(msg.height) || 0));
            contentHeight = h;
            if (modalMode) {
                frameEl.style.marginBottom = Math.max(0, h - modalMode.offset - modalMode.height) + 'px';
            } else if (Math.abs((parseFloat(frameEl.style.height) || 0) - h) > 1) {
                frameEl.style.height = h + 'px';
            }
            scheduleViewport();
        } else if (msg.type === 'starbot-push-scroll-to') {
            const rect = frameEl.getBoundingClientRect();
            const stickyH = stickyEl ? stickyEl.getBoundingClientRect().height : 0;
            const target = window.scrollY + rect.top + Math.max(0, Number(msg.offset) || 0) - stickyH - 8;
            window.scrollTo({ top: Math.max(0, target), behavior: 'smooth' });
        } else if (msg.type === 'starbot-push-request-viewport') {
            sendViewport();
        } else if (msg.type === 'starbot-push-modal') {
            const open = Boolean(msg.open) && active;
            setScrollLock('modal', open);
            if (open) enterModalMode(); else exitModalMode();
        } else if (msg.type === 'starbot-push-preview-open') {
            openFsLightbox(msg);
        } else if (msg.type === 'starbot-push-preview-update') {
            if (fsState.open) {
                if (typeof msg.url === 'string') fsState.url = msg.url;
                if (typeof msg.pending === 'boolean') fsState.pending = msg.pending;
                renderFsLightbox();
            }
        } else if (msg.type === 'starbot-push-preview-close') {
            closeFsLightbox();
        } else if (msg.type === 'starbot-push-auth-needed') {
            const token = getEffectiveAuth();
            if (token) {
                postToFrame({ type: 'starbot-push-auth', authHeader: token });
            }
        }
    });

    window.addEventListener('scroll', () => { if (active) scheduleViewport(); }, { passive: true });
    window.addEventListener('resize', () => {
        if (active) {
            scheduleViewport();
            syncTabHighlight(tabButton);
        }
        if (fsState.open) {
            renderFsLightbox();
        }
    });

    const observer = new MutationObserver(() => ensureMounted());
    function boot() {
        ensureMounted();
        const root = document.getElementById('starbot-config-center') || document.body;
        if (root) {
            observer.observe(root, { childList: true, subtree: true, attributes: true, attributeFilter: ['hidden'] });
        }
    }

    if (document.readyState === 'loading') {
        document.addEventListener('DOMContentLoaded', boot);
    } else {
        boot();
    }
})();
