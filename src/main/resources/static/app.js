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
                    segmentDuration
                }
            });
            state.draft = resp;
            $('optimizedText').value = resp.optimizedText;
            let meta = resp.displayName + ' · ' + resp.resolvedModelId;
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
                body: { draftId: draft.draftId, segmentDuration: draft.segmentDuration }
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
                        <span>费用 ¥${formatMoney(task.costAmount)}</span>
                        <span>${formatTime(task.createdAt)}</span>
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
                    <a href="${escapeHtml(url)}" target="_blank" rel="noopener">原文件</a>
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
                    ? `<a href="${escapeHtml(order.payUrl)}" target="_blank" rel="noopener">去支付</a>`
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
                <a href="${escapeHtml(order.payUrl)}" target="_blank" rel="noopener">前往收银台完成支付</a>
                <br/>支付完成后点击右上角「刷新」即可看到最新余额。`;
            await loadOrders();
        } catch (error) {
            toast(error.message, true);
        } finally {
            setBusy(btn, false);
        }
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
            toast('可修改原始描述后重新点击「优化提示词」');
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
            if (event.target === $('rechargeModal')) {
                $('rechargeModal').classList.add('hidden');
            }
        });
        $('rechargeForm').addEventListener('submit', handleRecharge);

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
