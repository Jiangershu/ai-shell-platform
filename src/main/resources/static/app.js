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
        pricing: {
            pointsPerYuan: 100,
            optimizeModel: 'kimi-k3.1-pro',
            optimizeInputPointsPerMillion: 1950,
            optimizeOutputPointsPerMillion: 10200
        },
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

    function formatPoints(value) {
        const num = Number(value || 0);
        return num.toLocaleString('zh-CN', { maximumFractionDigits: 2 });
    }

    function applyPricing(pricing) {
        if (!pricing) {
            return;
        }
        state.pricing = {
            pointsPerYuan: Number(pricing.pointsPerYuan || 100),
            optimizeModel: pricing.optimizeModel || 'kimi-k3.1-pro',
            optimizeInputPointsPerMillion: Number(pricing.optimizeInputPointsPerMillion || 1950),
            optimizeOutputPointsPerMillion: Number(pricing.optimizeOutputPointsPerMillion || 10200)
        };
        $('optimizeModelHint').textContent = state.pricing.optimizeModel;
        $('optimizeInputHint').textContent = formatPoints(state.pricing.optimizeInputPointsPerMillion);
        $('optimizeOutputHint').textContent = formatPoints(state.pricing.optimizeOutputPointsPerMillion);
        $('pointsPerYuanHint').textContent = formatPoints(state.pricing.pointsPerYuan);
        $('pointsPerYuanModal').textContent = formatPoints(state.pricing.pointsPerYuan);
        updateRechargePoints();
    }

    function updateRechargePoints() {
        const amount = Number($('rechargeAmount').value);
        const points = Number.isFinite(amount) && amount > 0
            ? amount * state.pricing.pointsPerYuan
            : 0;
        $('rechargePoints').textContent = formatPoints(points);
    }

    async function loadPricing() {
        try {
            applyPricing(await api('/api/pricing'));
        } catch (error) {
            console.error(error);
        }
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
        $('balanceValue').textContent = formatPoints(user.balance);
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
        select.innerHTML = options.map((m) => {
            const supports30s = Number(m.maxDurationSeconds) >= 30;
            const suffix = supports30s ? '（支持 30 秒）' : '';
            return `<option value="${escapeHtml(m.version)}">${escapeHtml(m.displayName)}${suffix}</option>`;
        }).join('');
        syncDurationLimits();
    }

    /** 当前所选模型对应的真实时长上限，完全由后端按真实模型 ID 下发。 */
    function currentModelMaxDuration() {
        const selected = state.models.find((m) => m.taskType === state.taskType
            && m.version === $('modelSelect').value);
        return selected && Number(selected.maxDurationSeconds) > 0
            ? Number(selected.maxDurationSeconds) : 15;
    }

    function renderModelHint() {
        const hint = $('modelDurationHint');
        if (!hint) {
            return;
        }
        if (state.taskType === 'IMAGE') {
            hint.textContent = '当前为文字生成图片，不按视频时长计费；视频与漫剧可选 5 个 Seedance 模型。';
            return;
        }
        const max = currentModelMaxDuration();
        hint.textContent = `已选模型最长支持 ${max} 秒；支持 30 秒的模型为 Seedance 2.5、Seedance 2.6（对应 2.5-flash），2.0 / 2.0 Fast / 2.0 Mini 最长 15 秒。`;
    }

    /** 按时长约束生成量，避免单个任务产出过多/过大的视频文件。 */
    function syncDurationLimits() {
        const durationInput = $('durationInput');
        const segmentInput = $('segmentDurationInput');
        const max = currentModelMaxDuration();
        if (state.taskType === 'VIDEO') {
            durationInput.min = '4';
            durationInput.max = String(max);
            if (!durationInput.value || Number(durationInput.value) > max) {
                durationInput.value = String(max);
            }
        } else if (state.taskType === 'COMIC') {
            // 漫剧与视频共用 Seedance 内容生成接口，总时长同样受所选模型单次上限约束
            durationInput.min = '5';
            durationInput.max = String(max);
            if (!durationInput.value || Number(durationInput.value) > max) {
                durationInput.value = String(max);
            }
            segmentInput.min = '4';
            segmentInput.max = String(Math.min(15, max));
            if (!segmentInput.value || Number(segmentInput.value) > Number(segmentInput.max)) {
                segmentInput.value = segmentInput.max;
            }
        }
        renderModelHint();
    }

    function validateDuration() {
        if (state.taskType === 'IMAGE') {
            return true;
        }
        syncDurationLimits();
        const durationInput = $('durationInput');
        const duration = Number(durationInput.value);
        const min = Number(durationInput.min);
        const max = Number(durationInput.max);
        if (!Number.isFinite(duration) || duration < min || duration > max) {
            toast(`生成时长需在 ${min}-${max} 秒之间（限制时长可避免生成过大的文件）`, true);
            return false;
        }
        if (state.taskType === 'COMIC') {
            const segment = Number($('segmentDurationInput').value);
            if (!Number.isFinite(segment) || segment < 4 || segment > 15) {
                toast('分镜时长需在 4-15 秒之间', true);
                return false;
            }
            if (Math.ceil(duration / segment) > 8) {
                toast('分镜数量不能超过 8 个，请调整总时长或分镜时长', true);
                return false;
            }
        }
        return true;
    }

    function hideDraftPanel() {
        state.draft = null;
        $('draftPanel').classList.add('hidden');
        $('modelSelect').disabled = false;
        $('durationInput').disabled = false;
        $('segmentDurationInput').disabled = false;
    }

    function switchTaskType(taskType) {
        state.taskType = taskType;
        hideDraftPanel();
        document.querySelectorAll('.seg-btn').forEach((btn) => {
            btn.classList.toggle('active', btn.dataset.taskType === taskType);
        });
        renderModelOptions();
        $('durationField').classList.toggle('hidden', taskType === 'IMAGE');
        $('segmentDurationField').classList.toggle('hidden', taskType !== 'COMIC');
        $('durationInput').value = taskType === 'COMIC' ? '15' : '5';
        syncDurationLimits();
        if (taskType === 'COMIC') {
            refreshEvenStoryboard();
        } else {
            $('storyboardPanel').classList.add('hidden');
            $('storyboardRows').innerHTML = '';
        }
    }

    async function optimizePrompt() {
        const originText = $('originText').value.trim();
        if (!originText) {
            toast('请先输入文字描述', true);
            return;
        }
        if (!validateDuration()) {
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
            showDraft(resp);
            toast('AI优化提示词已消耗 ' + formatPoints(resp.optimizeCost) + ' 积分（输入 '
                + formatPoints(resp.promptTokens) + ' / 输出 ' + formatPoints(resp.completionTokens) + ' tokens）');
        } catch (error) {
            toast(error.message, true);
        } finally {
            setBusy(btn, false);
        }
    }

    /** 展示 AI 优化后的提示词草稿，并用 AI 非均分分镜表覆盖常驻分镜表。 */
    function showDraft(resp) {
        state.draft = resp;
        $('draftTitle').textContent = 'AI优化后的提示词';
        $('optimizedText').value = resp.optimizedText;
        let meta = resp.displayName + ' · ' + resp.resolvedModelId + ' · ' + resp.aspectRatio;
        if (resp.segmentCount) {
            meta += ' · ' + resp.segmentCount + ' 个分镜（参考每镜 ' + resp.segmentDuration + ' 秒，可调整）';
        } else if (resp.duration) {
            meta += ' · ' + resp.duration + ' 秒';
        }
        $('draftMeta').textContent = meta;
        renderStoryboardJson(resp.storyboardJson);
        $('estimatedCost').textContent = formatPoints(resp.estimatedCost);
        $('draftPanel').classList.remove('hidden');
        // 草稿已锁定模型、总时长与参考分镜时长，避免与后端草稿参数不一致
        $('modelSelect').disabled = true;
        $('durationInput').disabled = true;
        $('segmentDurationInput').disabled = true;
        if (resp.balanceAfter !== undefined) {
            $('balanceValue').textContent = formatPoints(resp.balanceAfter);
        }
    }

    /** 按当前模型/总时长/参考分镜时长生成均分分镜表，并尽量保留用户已填写的逐镜描述。 */
    function refreshEvenStoryboard() {
        if (state.taskType !== 'COMIC' || state.draft) {
            return;
        }
        const total = Number($('durationInput').value);
        const target = Number($('segmentDurationInput').value);
        const cap = Math.min(15, currentModelMaxDuration());
        if (!Number.isFinite(total) || !Number.isFinite(target) || total < 5) {
            return;
        }
        const ref = Math.max(4, Math.min(15, target));
        let count = Math.min(8, Math.min(Math.floor(total / 4), Math.ceil(total / ref)));
        count = Math.max(1, count);
        while (count > 1 && Math.ceil(total / count) > cap) {
            count--;
        }
        const base = Math.floor(total / count);
        const remainder = total % count;
        const existing = Array.from(document.querySelectorAll('#storyboardRows .sb-prompt'))
            .map((el) => el.value.trim());
        const segments = [];
        for (let i = 0; i < count; i++) {
            const duration = base + (i < remainder ? 1 : 0);
            segments.push({
                no: i + 1,
                duration,
                prompt: existing[i] || defaultSegmentPrompt(i + 1, count, duration)
            });
        }
        renderStoryboard(segments);
    }

    function defaultSegmentPrompt(no, total, duration) {
        if (no === 1) {
            return `第 1 镜（共 ${total} 镜，约 ${duration} 秒）：开场建立场景与主体，保持角色形象、服装、场景光线与整体风格一致，为后续镜头做好衔接。`;
        }
        return `第 ${no} 镜（共 ${total} 镜，约 ${duration} 秒）：承接上一镜的动作与视线，推进剧情并展现新的景别或运动，保持角色形象、场景与光影风格统一。`;
    }

    function renderStoryboardJson(json) {
        if (!json) {
            refreshEvenStoryboard();
            return;
        }
        try {
            const parsed = JSON.parse(json);
            renderStoryboard(parsed.segments || []);
        } catch (error) {
            refreshEvenStoryboard();
        }
    }

    /** 展示并允许编辑均分或 AI 拆分出的分镜表；每段对应一次独立的 Seedance 调用。 */
    function renderStoryboard(segments) {
        const panel = $('storyboardPanel');
        const rows = $('storyboardRows');
        if (!Array.isArray(segments) || !segments.length) {
            panel.classList.add('hidden');
            rows.innerHTML = '';
            return;
        }
        const max = Math.min(15, currentModelMaxDuration());
        rows.innerHTML = segments.map((seg, index) => `
            <div class="storyboard-row" data-index="${index}">
                <span class="storyboard-no">镜 ${seg.no || index + 1}</span>
                <label>时长（秒）
                    <input class="sb-duration" type="number" min="4" max="${max}" value="${seg.duration}"/>
                </label>
                <label>本镜画面描述
                    <textarea class="sb-prompt" rows="2">${escapeHtml(seg.prompt || '')}</textarea>
                </label>
            </div>`).join('');
        panel.classList.remove('hidden');
    }

    /** 收集编辑后的分镜表并做本地校验，返回 JSON 字符串。 */
    function collectStoryboardJson(total) {
        const rowEls = Array.from(document.querySelectorAll('#storyboardRows .storyboard-row'));
        if (!rowEls.length) {
            return null;
        }
        const segments = rowEls.map((row, index) => ({
            no: index + 1,
            duration: Number(row.querySelector('.sb-duration').value),
            prompt: row.querySelector('.sb-prompt').value.trim()
        }));
        const sum = segments.reduce((acc, seg) => acc + (Number.isFinite(seg.duration) ? seg.duration : 0), 0);
        const cap = Math.min(15, currentModelMaxDuration());
        if (segments.some((seg) => !Number.isFinite(seg.duration) || seg.duration < 4 || seg.duration > cap)) {
            toast(`每个分镜时长需在 4-${cap} 秒之间`, true);
            return null;
        }
        if (segments.length > 8) {
            toast('分镜数量不能超过 8 个', true);
            return null;
        }
        if (segments.some((seg) => !seg.prompt)) {
            toast('请填写每个分镜的画面描述', true);
            return null;
        }
        if (sum !== total) {
            toast(`分镜时长之和（${sum} 秒）需等于总时长（${total} 秒）`, true);
            return null;
        }
        return JSON.stringify({ segments });
    }

    async function confirmDraft() {
        if (!state.draft) {
            return;
        }
        const draft = state.draft;
        const storyboardJson = state.taskType === 'COMIC'
            ? collectStoryboardJson(draft.duration) : null;
        if (storyboardJson === null && state.taskType === 'COMIC') {
            return;
        }
        const btn = $('confirmBtn');
        setBusy(btn, true, '创建任务中…');
        try {
            const resp = await api('/api/prompt/confirm', {
                method: 'POST',
                body: {
                    draftId: draft.draftId,
                    segmentDuration: draft.segmentDuration,
                    optimizedText: $('optimizedText').value.trim(),
                    aspectRatio: $('aspectRatioSelect').value,
                    storyboardJson
                }
            });
            hideDraftPanel();
            if (resp.balance !== undefined) {
                $('balanceValue').textContent = formatPoints(resp.balance);
            }
            toast('任务 #' + resp.taskId + ' 已创建，预扣 ' + formatPoints(resp.costAmount) + ' 积分');
            await loadTasks(true);
        } catch (error) {
            toast(error.message, true);
        } finally {
            setBusy(btn, false);
        }
    }

    async function directGenerate() {
        const originText = $('originText').value.trim();
        const isComic = state.taskType === 'COMIC';
        if (!originText && !isComic) {
            toast('请先输入文字描述', true);
            return;
        }
        if (!validateDuration()) {
            return;
        }
        const btn = $('directGenerateBtn');
        const duration = state.taskType === 'IMAGE' ? null : Number($('durationInput').value);
        const segmentDuration = isComic ? Number($('segmentDurationInput').value) : null;
        const payload = {
            originText,
            taskType: state.taskType,
            modelVersion: $('modelSelect').value,
            duration,
            segmentDuration,
            aspectRatio: $('aspectRatioSelect').value
        };
        if (isComic) {
            // 常驻分镜表中的用户编辑结果直接用于本次生成，不调用 AI 优化模型
            const storyboardJson = collectStoryboardJson(duration);
            if (storyboardJson === null) {
                return;
            }
            payload.storyboardJson = storyboardJson;
        }
        if (!originText && !(payload.storyboardJson && payload.storyboardJson.length > 2)) {
            toast('请先输入文字描述或填写分镜表', true);
            return;
        }
        setBusy(btn, true, '创建任务中…');
        try {
            const resp = await api('/api/prompt/direct', {
                method: 'POST',
                body: payload
            });
            hideDraftPanel();
            if (resp.balance !== undefined) {
                $('balanceValue').textContent = formatPoints(resp.balance);
            }
            toast('任务 #' + resp.taskId + ' 已创建，预扣 ' + formatPoints(resp.costAmount) + ' 积分');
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

    function parseStoryboardProgress(task) {
        if (!task || !task.extraJson) {
            return null;
        }
        try {
            const extra = JSON.parse(task.extraJson);
            if (!Array.isArray(extra.items) || !extra.items.length) {
                return null;
            }
            const succeeded = extra.items.filter((item) => item.status === 'SUCCEEDED').length;
            const failed = extra.items.find((item) => item.status === 'FAILED');
            return { total: extra.items.length, succeeded, failedNo: failed ? failed.no : null };
        } catch (error) {
            return null;
        }
    }

    function renderTaskCard(task) {
        const records = task.records || [];
        const progress = parseStoryboardProgress(task);
        const segmentTotal = progress ? progress.total : records.length;
        const promptText = task.prompt && task.prompt.length > 140 ? task.prompt.slice(0, 140) + '…' : (task.prompt || '');
        const error = task.errorMessage
            ? `<div class="task-error">失败原因：${escapeHtml(task.errorMessage)}</div>` : '';
        const progressText = progress
            ? `<span>分镜进度 ${progress.succeeded}/${progress.total}</span>` : '';
        const recordsHtml = records.length
            ? `<div class="records">${records.map((record) => renderRecord(record, segmentTotal)).join('')}</div>` : '';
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
                        ${progressText}
                        <span>消耗 ${formatPoints(task.costAmount)} 积分</span>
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

    function renderRecord(record, segmentTotal) {
        const url = record.url || '';
        const isSvgPreview = url.toLowerCase().includes('.svg');
        let media;
        if (record.mediaType === 'VIDEO' && !isSvgPreview) {
            media = `<video src="${escapeHtml(url)}" controls preload="metadata"></video>`;
        } else {
            media = `<img src="${escapeHtml(url)}" alt="${escapeHtml(record.mediaType)} 生成结果" loading="lazy"/>`;
        }
        const segmentLabel = record.segmentNo > 1 || record.taskId
            ? `分镜 ${record.segmentNo}${segmentTotal ? ' / ' + segmentTotal : ''}` : '';
        const typeLabel = record.mediaType === 'VIDEO' ? '视频' : '图片';
        return `
            <div class="record">
                ${media}
                <div class="record-foot">
                    <span>${typeLabel}${record.duration ? ' · ' + record.duration + 's' : ''}${segmentLabel ? ' · ' + segmentLabel : ''}</span>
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
                            <span>¥${formatMoney(order.amount)} → ${formatPoints(order.points)} 积分 <span class="badge status-${order.status}">${escapeHtml(order.statusText)}</span></span>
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
            panel.innerHTML = `订单 ${escapeHtml(order.orderNo)} 已创建，支付 ¥${formatMoney(order.amount)}，到账 ${formatPoints(order.points)} 积分。
                <button type="button" class="link-btn cashier-pay" data-pay-url="${escapeHtml(order.payUrl)}">前往收银台完成支付</button>
                <br/>将在当前页面打开收银台，支付完成后自动返回主页面并刷新积分。`;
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
        $('modelSelect').addEventListener('change', () => {
            syncDurationLimits();
            refreshEvenStoryboard();
        });
        $('durationInput').addEventListener('change', refreshEvenStoryboard);
        $('segmentDurationInput').addEventListener('change', refreshEvenStoryboard);
        $('resetStoryboardBtn').addEventListener('click', () => {
            document.querySelectorAll('#storyboardRows .sb-prompt').forEach((el) => {
                el.value = '';
            });
            refreshEvenStoryboard();
            toast('已按当前参考分镜时长重新均分');
        });
        $('optimizeBtn').addEventListener('click', optimizePrompt);
        $('directGenerateBtn').addEventListener('click', directGenerate);
        $('keepEditBtn').addEventListener('click', () => {
            $('originText').focus();
            toast('可修改原始描述或把优化结果粘回上方重新优化，也可直接编辑下方分镜与提示词');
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
            toast(event.data.status === 'SUCCESS' ? '支付成功，积分已到账' : '支付未完成');
            await closeCashier();
        });
        $('rechargeForm').addEventListener('submit', handleRecharge);
        $('rechargeAmount').addEventListener('input', updateRechargePoints);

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
        await loadPricing();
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
