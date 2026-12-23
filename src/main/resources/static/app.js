(() => {
    const TOKEN_KEY = 'aishell_token';
    const TYPE_LABELS = { IMAGE: '文字生成图片', VIDEO: '文字生成视频', COMIC: '文字生成漫剧' };
    const STATUS_LABELS = { QUEUED: '排队中', RUNNING: '生成中', SUCCEEDED: '已完成', FAILED: '失败', CANCELED: '已取消' };

    const state = {
        token: localStorage.getItem(TOKEN_KEY) || '',
        user: null,
        models: [],
        taskType: 'IMAGE',
        draft: null,
        page: 0,
        pageSize: 6,
        totalPages: 0,
        tasks: [],
        polling: null
    };

    const $ = (id) => document.getElementById(id);

    function escapeHtml(value) {
        if (value === null || value === undefined) {
            return '';
        }
        return String(value)
            .replaceAll('&', '&amp;')
            .replaceAll('<', '&lt;')
            .replaceAll('>', '&gt;')
            .replaceAll('"', '&quot;')
            .replaceAll("'", '&#39;');
    }

    function formatTime(value) {
        if (!value) {
            return '-';
        }
        return String(value).replace('T', ' ').slice(0, 19);
    }

    function formatMoney(value) {
        const num = Number(value || 0);
        return num.toFixed(2);
    }

    let toastTimer = null;

    function toast(message, isError = false) {
        const el = $('toast');
        el.textContent = message;
        el.classList.remove('hidden');
        el.classList.toggle('error', isError);
        clearTimeout(toastTimer);
        toastTimer = setTimeout(() => el.classList.add('hidden'), 3600);
    }

    async function api(path, options = {}) {
        const headers = Object.assign({ Accept: 'application/json' }, options.headers || {});
        if (options.body !== undefined && !(options.body instanceof FormData)) {
            headers['Content-Type'] = 'application/json';
            options.body = JSON.stringify(options.body);
        }
        if (state.token) {
            headers.Authorization = 'Bearer ' + state.token;
        }
        const response = await fetch(path, { ...options, headers });
        let data = null;
        const text = await response.text();
        if (text) {
            try {
                data = JSON.parse(text);
            } catch (e) {
                data = text;
            }
        }
        if (!response.ok) {
            if (response.status === 401 && state.token) {
                doLogout();
            }
            let message = '请求失败（' + response.status + '）';
            if (data && typeof data === 'object') {
                if (data.fieldErrors) {
                    message = Object.values(data.fieldErrors).join('；');
                } else if (data.error) {
                    message = data.error;
                }
            } else if (typeof data === 'string' && data) {
                message = data;
            }
            throw new Error(message);
        }
        return data;
    }

    function setBusy(button, busy, busyText) {
        if (!button) {
            return;
        }
        if (busy) {
            // 备份 innerHTML 而不是 textContent：按钮内可能包含 <span id="estimatedCost"> 等子节点，
            // 直接写 textContent 会把子节点永久移除，导致下次 $('estimatedCost') 取到 null。
            button.dataset.originalHtml = button.innerHTML;
            button.textContent = busyText || '处理中…';
            button.disabled = true;
        } else {
            if (button.dataset.originalHtml !== undefined) {
                button.innerHTML = button.dataset.originalHtml;
                delete button.dataset.originalHtml;
            }
            button.disabled = false;
        }
    }

    /* ---------------- 认证 ---------------- */

    function switchAuthTab(tab) {
        document.querySelectorAll('.tab-btn').forEach((btn) => {
            btn.classList.toggle('active', btn.dataset.authTab === tab);
        });
        $('loginForm').classList.toggle('hidden', tab !== 'login');
        $('registerForm').classList.toggle('hidden', tab !== 'register');
    }

    async function sendRegisterCode() {
        const email = $('regEmail').value.trim();
        const phone = $('regPhone').value.trim();
        if (!email && !phone) {
            toast('请先填写邮箱或手机号', true);
            return;
        }
        const target = phone || email;
        const targetType = phone ? 'PHONE' : 'EMAIL';
        const btn = $('sendCodeBtn');
        setBusy(btn, true, '发送中…');
        try {
            const resp = await api('/api/auth/send-code', {
                method: 'POST',
                body: { target, targetType, scene: 'REGISTER' }
            });
            if (resp.devCode) {
                toast('验证码已发送（开发模式验证码：' + resp.devCode + '）');
                $('regCode').value = resp.devCode;
            } else {
                toast(resp.message || '验证码已发送');
            }
        } catch (error) {
            toast(error.message, true);
        } finally {
            setBusy(btn, false);
        }
    }

    async function handleRegister(event) {
        event.preventDefault();
        const btn = event.submitter;
        const username = $('regUsername').value.trim();
        const email = $('regEmail').value.trim();
        const phone = $('regPhone').value.trim();
        const code = $('regCode').value.trim();
        const password = $('regPassword').value;
        if (!username && !email && !phone) {
            toast('请至少填写用户名、邮箱或手机号之一', true);
            return;
        }
        setBusy(btn, true, '注册中…');
        try {
            await api('/api/auth/register', {
                method: 'POST',
                body: {
                    username: username || null,
                    email: email || null,
                    phone: phone || null,
                    code: code || null,
                    password
                }
            });
            const account = username || phone || email;
            const loginResp = await api('/api/auth/login', {
                method: 'POST',
                body: { account, password }
            });
            onLoggedIn(loginResp);
            toast('注册成功，欢迎使用 AI 漫创工坊');
        } catch (error) {
            toast(error.message, true);
        } finally {
            setBusy(btn, false);
        }
    }

    async function handleLogin(event) {
        event.preventDefault();
        const btn = event.submitter;
        setBusy(btn, true, '登录中…');
        try {
            const resp = await api('/api/auth/login', {
                method: 'POST',
                body: { account: $('loginAccount').value.trim(), password: $('loginPassword').value }
            });
            onLoggedIn(resp);
        } catch (error) {
            toast(error.message, true);
        } finally {
            setBusy(btn, false);
        }
    }

    function onLoggedIn(resp) {
        state.token = resp.token;
        localStorage.setItem(TOKEN_KEY, resp.token);
        applyUser(resp.user);
        $('authView').classList.add('hidden');
        $('appView').classList.remove('hidden');
        loadTasks(true);
        startPolling();
    }

    function applyUser(user) {
        state.user = user;
        $('userName').textContent = user.username;
        $('balanceValue').textContent = '¥' + formatMoney(user.balance);
    }

    async function refreshMe(silent = false) {
        if (!state.token) {
            return;
        }
        try {
            const user = await api('/api/auth/me');
            applyUser(user);
        } catch (error) {
            if (!silent) {
                toast(error.message, true);
            }
        }
    }

    function doLogout() {
        state.token = '';
        state.user = null;
        state.draft = null;
        state.tasks = [];
        localStorage.removeItem(TOKEN_KEY);
        stopPolling();
        $('appView').classList.add('hidden');
        $('authView').classList.remove('hidden');
        $('rechargeModal').classList.add('hidden');
        $('trashModal').classList.add('hidden');
        $('confirmModal').classList.add('hidden');
        $('draftPanel').classList.add('hidden');
    }

    /* ---------------- 模型与创作 ---------------- */

    async function loadModels() {
        try {
            state.models = await api('/api/models');
        } catch (error) {
            state.models = [];
            toast('加载模型列表失败：' + error.message, true);
        }
        renderModelOptions();
    }

    function renderModelOptions() {
        const select = $('modelSelect');
        const options = state.models.filter((m) => m.taskType === state.taskType);
        select.innerHTML = options.map((m) =>
            `<option value="${escapeHtml(m.version)}">${escapeHtml(m.displayName)}</option>`
        ).join('');
    }

    function switchTaskType(taskType) {
        state.taskType = taskType;
        state.draft = null;
        $('draftPanel').classList.add('hidden');
        document.querySelectorAll('.seg-btn').forEach((btn) => {
            btn.classList.toggle('active', btn.dataset.taskType === taskType);
        });
        renderModelOptions();
        const durationField = $('durationField');
        const segmentField = $('segmentDurationField');
        durationField.classList.toggle('hidden', taskType === 'IMAGE');
        segmentField.classList.toggle('hidden', taskType !== 'COMIC');
        const durationInput = $('durationInput');
        if (taskType === 'VIDEO') {
            durationInput.min = '2';
            durationInput.max = '120';
            durationInput.value = '5';
        } else if (taskType === 'COMIC') {
            durationInput.min = '5';
            durationInput.max = '600';
            durationInput.value = '15';
        }
    }

    async function optimizePrompt() {
        const originText = $('originText').value.trim();
        if (!originText) {
            toast('请先输入原始文字描述', true);
            return;
        }
        const btn = $('optimizeBtn');
        const duration = state.taskType === 'IMAGE' ? null : Number($('durationInput').value);
        const segmentDuration = state.taskType === 'COMIC' ? Number($('segmentDurationInput').value) : null;
        setBusy(btn, true, '优化中…');
        try {
            const resp = await api('/api/prompt/optimize', {
                method: 'POST',
                body: {
                    originText,
                    taskType: state.taskType,
                    modelVersion: $('modelSelect').value,
                    duration,
                    segmentDuration,
                    aspectRatio: $('aspectRatioSelect').value
                }
            });
            state.draft = resp;
            $('optimizedText').value = resp.optimizedText;
            let meta = resp.displayName + ' · ' + resp.resolvedModelId + ' · ' + resp.aspectRatio;
            if (resp.segmentCount) {
                meta += ' · ' + resp.segmentCount + ' 个分镜（每镜 ' + resp.segmentDuration + ' 秒）';
            } else if (resp.duration) {
                meta += ' · ' + resp.duration + ' 秒';
            }
            $('draftMeta').textContent = meta;
            $('estimatedCost').textContent = formatMoney(resp.estimatedCost);
            $('draftPanel').classList.remove('hidden');
        } catch (error) {
            toast(error.message, true);
        } finally {
            setBusy(btn, false);
        }
    }

    async function confirmDraft() {
        if (!state.draft) {
            return;
        }
        const draft = state.draft;
        const btn = $('confirmBtn');
        setBusy(btn, true, '创建任务中…');
        try {
            const resp = await api('/api/prompt/confirm', {
                method: 'POST',
                body: {
                    draftId: draft.draftId,
                    segmentDuration: draft.segmentDuration,
                    optimizedText: $('optimizedText').value.trim(),
                    aspectRatio: $('aspectRatioSelect').value
                }
            });
            state.draft = null;
            $('draftPanel').classList.add('hidden');
            if (resp.balance !== undefined) {
                $('balanceValue').textContent = '¥' + formatMoney(resp.balance);
            }
            toast('任务 #' + resp.taskId + ' 已创建，预扣 ¥' + formatMoney(resp.costAmount));
            await loadTasks(true);
        } catch (error) {
            toast(error.message, true);
        } finally {
            setBusy(btn, false);
        }
    }

    /* ---------------- 任务与历史 ---------------- */

    async function loadTasks(reset) {
        if (!state.token) {
            return;
        }
        if (reset) {
            state.page = 0;
        }
        try {
            const resp = await api('/api/tasks?page=' + state.page + '&size=' + state.pageSize);
            state.totalPages = resp.totalPages;
            if (state.page === 0) {
                state.tasks = resp.items;
            } else {
                state.tasks = state.tasks.concat(resp.items);
            }
            renderTasks();
            const hasActive = state.tasks.some((t) => t.status === 'QUEUED' || t.status === 'RUNNING');
            $('loadMoreBtn').classList.toggle('hidden', state.page + 1 >= state.totalPages);
            if (!hasActive && state.wasActive) {
                refreshMe(true);
            }
            state.wasActive = hasActive;
        } catch (error) {
            console.error(error);
        }
    }

    async function loadMore() {
        state.page += 1;
        await loadTasks(false);
    }

    function renderTasks() {
        const container = $('taskList');
        if (!state.tasks.length) {
            container.innerHTML = '<p class="empty">暂无任务，从左侧开始你的第一次创作吧。</p>';
            return;
        }
        container.innerHTML = state.tasks.map(renderTaskCard).join('');
    }

    function renderTaskCard(task) {
        const records = task.records || [];
        const promptText = task.prompt && task.prompt.length > 140 ? task.prompt.slice(0, 140) + '…' : (task.prompt || '');
        const error = task.errorMessage
            ? `<div class="task-error">失败原因：${escapeHtml(task.errorMessage)}</div>` : '';
        const recordsHtml = records.length
            ? `<div class="records">${records.map(renderRecord).join('')}</div>` : '';
        return `
            <article class="task-card">
                <div class="task-head">
                    <div class="task-title">
                        <span>${TYPE_LABELS[task.taskType] || task.taskType} · ${escapeHtml(task.modelVersion || '')}</span>
                        <span class="badge ${escapeHtml(task.status)}">${STATUS_LABELS[task.status] || task.status}</span>
                    </div>
                    <div class="task-meta">
                        <span>#${task.id}</span>
                        ${task.aspectRatio ? `<span>${escapeHtml(task.aspectRatio)}</span>` : ''}
                        <span>费用 ¥${formatMoney(task.costAmount)}</span>
                        <span>${formatTime(task.createdAt)}</span>
                        <button type="button" class="link-btn danger task-delete"
                                data-task-id="${task.id}">删除任务</button>
                    </div>
                </div>
                <p class="task-prompt">${escapeHtml(promptText)}</p>
                ${error}
                ${recordsHtml}
            </article>`;
    }

    function renderRecord(record) {
        const url = record.url || '';
        const isSvgPreview = url.toLowerCase().includes('.svg');
        let media;
        if (record.mediaType === 'VIDEO' && !isSvgPreview) {
            media = `<video src="${escapeHtml(url)}" controls preload="metadata"></video>`;
        } else {
            media = `<img src="${escapeHtml(url)}" alt="${escapeHtml(record.mediaType)} 生成结果" loading="lazy"/>`;
        }
        const segmentLabel = record.segmentNo > 1 || record.taskId ? `分镜 ${record.segmentNo}` : '';
        const typeLabel = record.mediaType === 'VIDEO' ? '视频' : '图片';
        return `
            <div class="record">
                ${media}
                <div class="record-foot">
                    <span>${typeLabel}${record.duration ? ' · ' + record.duration + 's' : ''} · ${segmentLabel}</span>
                    <span class="record-actions">
                        <a href="${escapeHtml(url)}" target="_blank" rel="noopener">原文件</a>
                        <button type="button" class="link-btn danger record-delete"
                                data-record-id="${record.id}">删除</button>
                    </span>
                </div>
            </div>`;
    }

    function startPolling() {
        stopPolling();
        state.polling = setInterval(async () => {
            if (!state.token) {
                return;
            }
            const hasActive = state.tasks.some((t) => t.status === 'QUEUED' || t.status === 'RUNNING');
            if (hasActive) {
                await loadTasks(true);
                await refreshMe(true);
            }
            if (!$('rechargeModal').classList.contains('hidden')) {
                await loadOrders();
            }
        }, 3000);
    }

    function stopPolling() {
        if (state.polling) {
            clearInterval(state.polling);
            state.polling = null;
        }
    }

    /* ---------------- 删除与回收站 ---------------- */

    function askConfirm(title, message, onConfirm) {
        const modal = $('confirmModal');
        $('confirmTitle').textContent = title;
        $('confirmMessage').textContent = message;
        const okBtn = $('confirmOkBtn');
        const cancelBtn = $('confirmCancelBtn');
        const close = () => {
            modal.classList.add('hidden');
            okBtn.onclick = null;
            cancelBtn.onclick = null;
        };
        okBtn.onclick = async () => {
            close();
            await onConfirm();
        };
        cancelBtn.onclick = close;
        modal.classList.remove('hidden');
    }

    async function trashRecord(recordId) {
        askConfirm(
            '删除作品',
            '确定将该作品移入回收站吗？若这是该任务的最后一个作品，任务描述与历史记录会一并移入；仍需在回收站中再次删除才会彻底清理文件。',
            async () => {
                try {
                    await api('/api/records/' + recordId + '/trash', { method: 'POST' });
                    toast('已移入回收站');
                    await loadTasks(true);
                    if (!$('trashModal').classList.contains('hidden')) {
                        await loadTrash();
                    }
                } catch (error) {
                    toast(error.message, true);
                }
            });
    }

    async function trashTask(taskId) {
        askConfirm(
            '删除任务',
            '确定将该任务及其全部作品一起移入回收站吗？任务描述与历史记录会同步移入，仍需在回收站中再次删除才会彻底清理文件。',
            async () => {
                try {
                    await api('/api/tasks/' + taskId + '/trash', { method: 'POST' });
                    toast('任务已移入回收站');
                    await loadTasks(true);
                    if (!$('trashModal').classList.contains('hidden')) {
                        await loadTrash();
                    }
                } catch (error) {
                    toast(error.message, true);
                }
            });
    }

    function openTrash() {
        $('trashModal').classList.remove('hidden');
        loadTrash();
    }

    async function loadTrash() {
        const list = $('trashList');
        list.innerHTML = '<p class="empty">加载中…</p>';
        try {
            const resp = await api('/api/records/trash?page=0&size=100');
            if (!resp.items || !resp.items.length) {
                list.innerHTML = '<p class="empty">回收站为空</p>';
                return;
            }
            list.innerHTML = resp.items.map(renderTrashItem).join('');
        } catch (error) {
            list.innerHTML = '<p class="empty">回收站加载失败</p>';
            toast(error.message, true);
        }
    }

    function renderTrashItem(record) {
        const typeLabel = record.mediaType === 'VIDEO' ? '视频' : '图片';
        const size = record.width && record.height ? ` · ${record.width}×${record.height}` : '';
        const promptText = record.prompt && record.prompt.length > 100
            ? record.prompt.slice(0, 100) + '…' : (record.prompt || '');
        const promptHtml = promptText ? `<span class="trash-prompt">${escapeHtml(promptText)}</span>` : '';
        return `
            <div class="trash-item">
                <div class="trash-main">
                    <span>${typeLabel}${record.duration ? ' · ' + record.duration + 's' : ''}${size} · 任务 #${record.taskId}</span>
                    ${promptHtml}
                    <span class="trash-meta">${formatTime(record.createdAt)}</span>
                </div>
                <span class="trash-actions">
                    <a href="${escapeHtml(record.url || '')}" target="_blank" rel="noopener">查看</a>
                    <button type="button" class="link-btn trash-restore"
                            data-record-id="${record.id}">还原</button>
                    <button type="button" class="link-btn danger trash-purge"
                            data-record-id="${record.id}">彻底删除</button>
                </span>
            </div>`;
    }

    async function restoreRecord(recordId) {
        try {
            await api('/api/records/' + recordId + '/restore', { method: 'POST' });
            toast('已还原到历史记录');
            await loadTrash();
            await loadTasks(true);
        } catch (error) {
            toast(error.message, true);
        }
    }

    async function purgeRecord(recordId) {
        askConfirm(
            '彻底删除',
            '彻底删除后会同时清理对象存储中的文件，且无法恢复。确定继续吗？',
            async () => {
                try {
                    await api('/api/records/' + recordId, { method: 'DELETE' });
                    toast('已彻底删除');
                    await loadTrash();
                    await loadTasks(true);
                } catch (error) {
                    toast(error.message, true);
                }
            });
    }

    /** 签名链接过期或文件缺失时，重新拉取列表以换取新链接（60 秒内最多一次）。 */
    let lastMediaRefreshAt = 0;

    function refreshRecordsAfterMediaError() {
        const now = Date.now();
        if (now - lastMediaRefreshAt < 60000) {
            return;
        }
        lastMediaRefreshAt = now;
        loadTasks(true);
    }

    /* ---------------- 充值 ---------------- */

    async function openRecharge() {
        $('rechargeModal').classList.remove('hidden');
        $('payResult').classList.add('hidden');
        await loadOrders();
    }

    async function loadOrders() {
        try {
            const resp = await api('/api/recharge/orders?page=0&size=8');
            const list = $('orderList');
            if (!resp.items || !resp.items.length) {
                list.innerHTML = '<p class="empty">暂无充值订单</p>';
                return;
            }
            list.innerHTML = resp.items.map((order) => {
                const action = order.status === 0 && order.payUrl
                    ? `<button type="button" class="link-btn cashier-pay" data-pay-url="${escapeHtml(order.payUrl)}">去支付</button>`
                    : '';
                return `
                    <div class="order-item">
                        <div class="order-main">
                            <span>¥${formatMoney(order.amount)} <span class="badge status-${order.status}">${escapeHtml(order.statusText)}</span></span>
                            <span class="order-no">${escapeHtml(order.orderNo)} · ${formatTime(order.createdAt)}</span>
                        </div>
                        ${action}
                    </div>`;
            }).join('');
        } catch (error) {
            console.error(error);
        }
    }

    async function handleRecharge(event) {
        event.preventDefault();
        const btn = event.submitter;
        const amount = Number($('rechargeAmount').value);
        if (!amount || amount <= 0) {
            toast('请输入正确的充值金额', true);
            return;
        }
        setBusy(btn, true, '创建订单中…');
        try {
            const order = await api('/api/recharge/create', {
                method: 'POST',
                body: { amount }
            });
            const panel = $('payResult');
            panel.classList.remove('hidden');
            panel.innerHTML = `订单 ${escapeHtml(order.orderNo)} 已创建，金额 ¥${formatMoney(order.amount)}。
                <button type="button" class="link-btn cashier-pay" data-pay-url="${escapeHtml(order.payUrl)}">前往收银台完成支付</button>
                <br/>将在当前页面打开收银台，支付完成后自动返回主页面并刷新余额。`;
            await loadOrders();
        } catch (error) {
            toast(error.message, true);
        } finally {
            setBusy(btn, false);
        }
    }

    /* ---------------- 收银台 ---------------- */

    function openCashier(payUrl) {
        if (!payUrl) {
            return;
        }
        $('rechargeModal').classList.add('hidden');
        $('cashierFrame').src = payUrl;
        $('cashierModal').classList.remove('hidden');
    }

    async function closeCashier() {
        $('cashierModal').classList.add('hidden');
        $('cashierFrame').src = 'about:blank';
        await refreshMe(true);
        await loadTasks(true);
        await loadOrders();
    }

    /* ---------------- 初始化 ---------------- */

    function bindEvents() {
        document.querySelectorAll('.tab-btn').forEach((btn) => {
            btn.addEventListener('click', () => switchAuthTab(btn.dataset.authTab));
        });
        $('loginForm').addEventListener('submit', handleLogin);
        $('registerForm').addEventListener('submit', handleRegister);
        $('sendCodeBtn').addEventListener('click', sendRegisterCode);

        document.querySelectorAll('.seg-btn').forEach((btn) => {
            btn.addEventListener('click', () => switchTaskType(btn.dataset.taskType));
        });
        $('optimizeBtn').addEventListener('click', optimizePrompt);
        $('keepEditBtn').addEventListener('click', () => {
            $('originText').focus();
            toast('可修改原始描述或把优化结果粘回上方重新优化，也可直接编辑下方结果');
        });
        $('confirmBtn').addEventListener('click', confirmDraft);

        $('refreshBtn').addEventListener('click', async () => {
            await refreshMe();
            await loadTasks(true);
            toast('已刷新');
        });
        $('logoutBtn').addEventListener('click', doLogout);
        $('loadMoreBtn').addEventListener('click', loadMore);

        $('rechargeBtn').addEventListener('click', openRecharge);
        $('closeRechargeBtn').addEventListener('click', () => $('rechargeModal').classList.add('hidden'));
        $('rechargeModal').addEventListener('click', (event) => {
            const payBtn = event.target.closest('.cashier-pay');
            if (payBtn) {
                openCashier(payBtn.dataset.payUrl);
                return;
            }
            if (event.target === $('rechargeModal')) {
                $('rechargeModal').classList.add('hidden');
            }
        });
        $('closeCashierBtn').addEventListener('click', closeCashier);
        $('cashierModal').addEventListener('click', (event) => {
            if (event.target === $('cashierModal')) {
                closeCashier();
            }
        });
        window.addEventListener('message', async (event) => {
            if (event.origin !== location.origin || !event.data || event.data.type !== 'MOCK_PAY_DONE') {
                return;
            }
            toast(event.data.status === 'SUCCESS' ? '支付成功，余额已更新' : '支付未完成');
            await closeCashier();
        });
        $('rechargeForm').addEventListener('submit', handleRecharge);

        $('trashBtn').addEventListener('click', openTrash);
        $('closeTrashBtn').addEventListener('click', () => $('trashModal').classList.add('hidden'));
        $('trashModal').addEventListener('click', (event) => {
            if (event.target === $('trashModal')) {
                $('trashModal').classList.add('hidden');
            }
        });

        // 列表内的删除按钮与回收站操作使用事件委托，避免重新渲染后重复绑定
        $('taskList').addEventListener('click', (event) => {
            const taskBtn = event.target.closest('.task-delete');
            if (taskBtn) {
                trashTask(Number(taskBtn.dataset.taskId));
                return;
            }
            const btn = event.target.closest('.record-delete');
            if (btn) {
                trashRecord(Number(btn.dataset.recordId));
            }
        });
        $('trashList').addEventListener('click', (event) => {
            const restoreBtn = event.target.closest('.trash-restore');
            if (restoreBtn) {
                restoreRecord(Number(restoreBtn.dataset.recordId));
                return;
            }
            const btn = event.target.closest('.trash-purge');
            if (btn) {
                purgeRecord(Number(btn.dataset.recordId));
            }
        });
        // 签名链接过期会导致媒体加载失败，捕获阶段监听后重新拉取列表换成新签名
        $('taskList').addEventListener('error', (event) => {
            const target = event.target;
            if (target && (target.tagName === 'IMG' || target.tagName === 'VIDEO')) {
                refreshRecordsAfterMediaError();
            }
        }, true);

        window.addEventListener('focus', async () => {
            if (!state.token) {
                return;
            }
            await refreshMe(true);
            await loadTasks(true);
            if (!$('rechargeModal').classList.contains('hidden')) {
                await loadOrders();
            }
        });
    }

    async function init() {
        bindEvents();
        await loadModels();
        switchTaskType('IMAGE');
        if (state.token) {
            try {
                const user = await api('/api/auth/me');
                applyUser(user);
                $('authView').classList.add('hidden');
                $('appView').classList.remove('hidden');
                await loadTasks(true);
                startPolling();
            } catch (error) {
                doLogout();
            }
        }
    }

    init();
})();
