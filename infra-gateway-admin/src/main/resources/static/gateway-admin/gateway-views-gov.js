(function () {
    "use strict";

    var Api = window.GatewayApi;
    var U = window.GatewayUtils;
    var Icons = window.GatewayIcons;
    var Theme = window.GatewayTheme;
    var State = window.GatewayState;
    var Shell = window.GatewayShell;

    /* =====================================================================
     * 4. 灰度发布与流量治理视图（全宽动态光轨拓扑 + 3 列策略控制卡）
     * ===================================================================== */
    var trafficState = { serviceId: null };

    function buildTrafficTopologySvg(pol, svc, isBento) {
        var canary = Math.max(0, Math.min(100, Number(pol.canary_weight || 0)));
        var stable = 100 - canary;
        var hasMirror = !!(pol.mirror_enabled && Number(pol.mirror_ratio || 0) > 0);
        var mirrorRatio = Math.max(0, Math.min(100, Number(pol.mirror_ratio || 0)));
        var totalQps = Number((State.overview && State.overview.total_qps) || 0);
        var qpsLabel = totalQps > 0 ? (U.fmtNum(totalQps) + " req/s") : (U.esc(svc.load_balancer || "ROUND_ROBIN") + " 调度");
        var stableSub = totalQps > 0
            ? (U.fmtNum(Math.round(totalQps * stable / 100)) + " QPS · 主干稳定承接")
            : ("主干承接 " + stable + "% 流量 · " + (svc.protocol || "HTTP"));
        var canarySub = (totalQps > 0 ? (U.fmtNum(Math.round(totalQps * canary / 100)) + " QPS") : ("权重分流 " + canary + "%")) +
            (pol.header_enabled && pol.header_key ? (" + " + pol.header_key + "=" + (pol.header_value || "*")) : "");
        var coreStart = isBento ? "#2563eb" : "#4f46e5";
        var coreEnd = isBento ? "#7c3aed" : "#6366f1";
        var stableCol = isBento ? "#2563eb" : "#4f46e5";
        var stableStroke = isBento ? "#bfdbfe" : "#c7d2fe";
        var stableTxt = isBento ? "#1d4ed8" : "#4338ca";
        var cardFill = isBento ? "rgba(255,255,255,0.92)" : "#ffffff";

        return '<svg viewBox="0 0 860 246" style="width:100%;min-width:640px;height:auto;display:block" role="img" aria-label="金丝雀灰度与影子镜像动态拓扑">' +
            "<defs>" +
            '<linearGradient id="gwTfCoreGrad" x1="0" y1="0" x2="1" y2="1">' +
            '<stop offset="0%" stop-color="' + coreStart + '"/><stop offset="100%" stop-color="' + coreEnd + '"/>' +
            "</linearGradient>" +
            "</defs>" +
            /* 三条动态粗细光轨 + 核心实线 */
            '<path id="gw-tf-p-s" d="M 208 123 C 330 123, 370 46, 535 46" fill="none" stroke="' + stableCol + '" stroke-width="' + Math.max(2.5, stable / 9).toFixed(1) + '" stroke-opacity="0.24"/>' +
            '<path d="M 208 123 C 330 123, 370 46, 535 46" fill="none" stroke="' + stableCol + '" stroke-width="2.2"/>' +
            '<path id="gw-tf-p-c" d="M 208 123 C 330 123, 370 123, 535 123" fill="none" stroke="#f59e0b" stroke-width="' + Math.max(1.8, canary / 9).toFixed(1) + '" stroke-opacity="' + (canary > 0 ? "0.30" : "0.14") + '"/>' +
            '<path d="M 208 123 C 330 123, 370 123, 535 123" fill="none" stroke="#f59e0b" stroke-width="2.2" stroke-dasharray="' + (canary > 0 ? "none" : "5 5") + '" stroke-opacity="' + (canary > 0 ? "1" : "0.45") + '"/>' +
            '<path id="gw-tf-p-m" d="M 208 123 C 330 123, 370 200, 535 200" fill="none" stroke="#8b5cf6" stroke-width="' + (hasMirror ? Math.max(2, mirrorRatio / 18).toFixed(1) : "1.4") + '" stroke-dasharray="6 5" stroke-opacity="' + (hasMirror ? "0.8" : "0.22") + '"/>' +
            /* 流动粒子 */
            (stable > 0 ? '<circle r="4.5" fill="' + stableCol + '"><animateMotion dur="1.65s" repeatCount="indefinite" path="M 208 123 C 330 123, 370 46, 535 46"/></circle>' : "") +
            (canary > 0 ? '<circle r="4.5" fill="#f59e0b"><animateMotion dur="1.85s" repeatCount="indefinite" path="M 208 123 C 330 123, 370 123, 535 123"/></circle>' : "") +
            (hasMirror ? '<circle r="3.8" fill="#8b5cf6"><animateMotion dur="2.25s" repeatCount="indefinite" path="M 208 123 C 330 123, 370 200, 535 200"/></circle>' : "") +
            /* 左侧分流核心块 */
            '<rect x="16" y="74" width="192" height="98" rx="20" fill="url(#gwTfCoreGrad)"/>' +
            '<text x="112" y="109" text-anchor="middle" fill="#ffffff" font-size="14" font-weight="700">InfraGW 分流核</text>' +
            '<text x="112" y="131" text-anchor="middle" fill="#dbeafe" font-size="11.5" class="mono">' + U.esc((svc.service_key || svc.service_name || "service").slice(0, 22)) + "</text>" +
            '<text x="112" y="151" text-anchor="middle" fill="#a7f3d0" font-size="11.5" class="mono">' + U.esc(qpsLabel) + "</text>" +
            /* 线上悬浮白色胶囊 */
            '<rect x="334" y="32" width="126" height="28" rx="14" fill="rgba(255,255,255,0.95)" stroke="' + stableStroke + '"/>' +
            '<text x="397" y="50" text-anchor="middle" fill="' + stableTxt + '" font-size="12" font-weight="700" class="mono">稳定 ' + stable + "%</text>" +
            '<rect x="334" y="109" width="126" height="28" rx="14" fill="rgba(255,255,255,0.95)" stroke="#fde68a"/>' +
            '<text x="397" y="127" text-anchor="middle" fill="#b45309" font-size="12" font-weight="700" class="mono">金丝雀 ' + canary + "%</text>" +
            '<rect x="334" y="186" width="126" height="28" rx="14" fill="rgba(255,255,255,0.95)" stroke="#ddd6fe"/>' +
            '<text x="397" y="204" text-anchor="middle" fill="#6d28d9" font-size="12" font-weight="600" class="mono">' + (hasMirror ? ("镜像 " + mirrorRatio + "%") : "镜像暂停") + "</text>" +
            /* 右侧三张目标集群卡片 */
            '<rect x="535" y="16" width="306" height="60" rx="16" fill="' + cardFill + '" stroke="' + stableStroke + '" stroke-width="1.3"/>' +
            '<text x="554" y="40" fill="#111827" font-size="13" font-weight="700">Stable (' + U.esc(pol.stable_version || "v1") + ")</text>" +
            '<text x="554" y="59" fill="#64748b" font-size="11.5" class="mono">' + U.esc(stableSub.slice(0, 38)) + "</text>" +
            '<rect x="535" y="93" width="306" height="60" rx="16" fill="' + cardFill + '" stroke="#fde68a" stroke-width="1.3"/>' +
            '<text x="554" y="117" fill="#111827" font-size="13" font-weight="700">Canary (' + U.esc(pol.canary_version || "v2-canary") + ")</text>" +
            '<text x="554" y="136" fill="#b45309" font-size="11.5" class="mono">' + U.esc(canarySub.slice(0, 38)) + "</text>" +
            '<rect x="535" y="170" width="306" height="60" rx="16" fill="' + cardFill + '" stroke="#ddd6fe" stroke-width="1.3" stroke-opacity="' + (hasMirror ? "1" : "0.5") + '"/>' +
            '<text x="554" y="194" fill="#111827" font-size="13" font-weight="700">Shadow 异步镜像集群</text>' +
            '<text x="554" y="213" fill="#64748b" font-size="11.5" class="mono">' + U.esc((pol.mirror_target || "未配置镜像目标地址").slice(0, 38)) + "</text>" +
            "</svg>";
    }

    Shell.registerView("traffic", {
        mount: function (container, params, seq) {
            var self = this;
            return Promise.all([
                Api.request("/services", { abortKey: "traffic-svc" }),
                Api.request("/traffic-policies", { abortKey: "traffic-pol" })
            ]).then(function (res) {
                if (seq !== Shell.renderSeq) return;
                State.services = Array.isArray(res[0]) ? res[0] : [];
                State.trafficPolicies = Array.isArray(res[1]) ? res[1] : [];
                if (!trafficState.serviceId && State.services.length > 0) {
                    trafficState.serviceId = State.services[0].id;
                }
                self.render(container);
            });
        },
        render: function (container) {
            var self = this;
            var isBento = Theme.get() === "bento";

            if (State.services.length === 0) {
                container.innerHTML = '<div class="gw-page-head">' +
                    '<div><h1 class="gw-page-title">金丝雀灰度与流量治理拓扑</h1>' +
                    '<p class="gw-page-sub">流畅光轨实时反映主干、金丝雀、Header 精准染色与异步影子镜像流量分配。</p></div>' +
                    '<button type="button" class="gw-btn" id="gw-tf-refresh">' + Icons.refresh + "刷新策略</button></div>" +
                    '<div class="gw-empty-box"><div style="font-weight:650">暂无可编排的上游服务</div>' +
                    '<p class="gw-muted">请先在「上游节点」创建服务集群后再配置灰度与熔断策略。</p>' +
                    '<button type="button" class="gw-btn gw-btn-primary" id="gw-tf-go-up">前往创建上游</button></div>';
                container.querySelector("#gw-tf-refresh").addEventListener("click", function () { Shell.navigate("traffic", null, true); });
                container.querySelector("#gw-tf-go-up").addEventListener("click", function () { Shell.navigate("upstreams"); });
                return;
            }

            var svc = State.services.find(function (s) { return String(s.id) === String(trafficState.serviceId); }) || State.services[0];
            trafficState.serviceId = svc.id;
            var existing = State.trafficPolicies.find(function (p) { return String(p.service_id) === String(svc.id); });
            var pol = Object.assign({
                service_id: svc.id,
                stable_version: "v1",
                canary_version: "v2-canary",
                canary_weight: 0,
                header_enabled: false,
                header_key: "X-Canary",
                header_value: "beta",
                mirror_enabled: false,
                mirror_ratio: 10,
                mirror_target: "",
                cb_enabled: true,
                cb_error_pct: 5,
                cb_min_requests: 100,
                cb_break_sec: 30
            }, existing || {});

            var svcOptions = State.services.map(function (s) {
                var p = State.trafficPolicies.find(function (x) { return String(x.service_id) === String(s.id); });
                var w = p ? Number(p.canary_weight || 0) : 0;
                return '<option value="' + U.escAttr(s.id) + '"' + (String(s.id) === String(svc.id) ? " selected" : "") + ">" +
                    U.esc(s.service_name + " (" + s.service_key + ") · 灰度 " + w + "%") + "</option>";
            }).join("");

            var headHtml = '<div class="gw-page-head">' +
                '<div><h1 class="gw-page-title">金丝雀灰度与流量治理拓扑</h1>' +
                '<p class="gw-page-sub">动态光轨实时反映主干、金丝雀、Header 精准染色与异步影子镜像流量分配。</p></div>' +
                '<div class="gw-flex gw-wrap gw-items-center gw-gap-2">' +
                '<select id="gw-tf-svc-sel" class="gw-select mono" style="width:auto;min-width:210px" aria-label="选择目标服务">' + svcOptions + "</select>" +
                '<button type="button" class="gw-btn gw-btn-sm" id="gw-tf-q0">全量回滚 (0%)</button>' +
                '<button type="button" class="gw-btn gw-btn-sm" id="gw-tf-q100">全量放量 (100%)</button>' +
                '<button type="button" class="gw-btn gw-btn-primary" id="gw-tf-save">保存并生效</button></div></div>';

            var topoCard = '<div class="gw-card">' +
                '<div class="gw-well" style="overflow-x:auto;padding:16px" id="gw-tf-svg">' +
                buildTrafficTopologySvg(pol, svc, isBento) + "</div></div>";

            var wNow = Number(pol.canary_weight || 0);
            var presetBtns = [0, 10, 20, 50, 100].map(function (v) {
                var activeStyle = wNow === v ? ' style="flex:1;background:var(--gw-amber-soft);color:var(--gw-amber);border-color:var(--gw-amber-border)"' : ' style="flex:1"';
                return '<button type="button" class="gw-btn gw-btn-sm mono" data-tf-preset="' + v + '"' + activeStyle + ">" + v + "%</button>";
            }).join("");

            var cardCanary = '<section class="gw-card gw-stack-md">' +
                '<div class="gw-flex gw-between gw-items-center"><h2 class="gw-sec-title" style="font-size:14px">金丝雀权重与 Header 染色</h2>' +
                '<span class="gw-pill mono gw-pill-amber" id="gw-tf-wpill">' + wNow + "%</span></div>" +
                '<div class="gw-stack-sm">' +
                '<input id="gw-tf-weight" type="range" min="0" max="100" step="5" value="' + U.escAttr(wNow) + '" class="gw-range">' +
                '<div class="gw-flex gw-gap-1" id="gw-tf-presets">' + presetBtns + "</div></div>" +
                '<div class="gw-grid gw-grid-2">' +
                '<label class="gw-field"><span class="gw-faint" style="font-size:11px">稳定版本标签</span><input id="gw-tf-stable" class="gw-input mono" value="' + U.escAttr(pol.stable_version) + '"></label>' +
                '<label class="gw-field"><span class="gw-faint" style="font-size:11px">灰度版本标签</span><input id="gw-tf-canary" class="gw-input mono" value="' + U.escAttr(pol.canary_version) + '"></label></div>' +
                '<div class="gw-divider"></div>' +
                '<div class="gw-stack-sm">' +
                '<div class="gw-flex gw-between gw-items-center"><span class="gw-label">Header 精准命中</span>' +
                '<button type="button" class="gw-switch" id="gw-tf-hdr-on" role="switch" aria-checked="' + (pol.header_enabled ? "true" : "false") + '"><span class="gw-switch-thumb"></span></button></div>' +
                '<div class="gw-grid gw-grid-2">' +
                '<input id="gw-tf-hdr-k" class="gw-input mono" value="' + U.escAttr(pol.header_key) + '" placeholder="X-Canary">' +
                '<input id="gw-tf-hdr-v" class="gw-input mono" value="' + U.escAttr(pol.header_value) + '" placeholder="beta"></div></div></section>';

            var cardMirror = '<section class="gw-card gw-stack-md">' +
                '<div class="gw-flex gw-between gw-items-center"><h2 class="gw-sec-title" style="font-size:14px">影子流量异步镜像</h2>' +
                '<button type="button" class="gw-switch" id="gw-tf-mir-on" role="switch" aria-checked="' + (pol.mirror_enabled ? "true" : "false") + '"><span class="gw-switch-thumb"></span></button></div>' +
                '<p class="gw-muted" style="font-size:12px;line-height:1.6">按采样比例异步复制真实生产请求至影子集群做回归压测，响应自动丢弃、零影响主链路耗时。</p>' +
                '<div class="gw-stack-sm">' +
                '<div class="gw-flex gw-between gw-items-center" style="font-size:12px"><span class="gw-muted">异步镜像比例</span>' +
                '<strong class="mono" style="color:var(--gw-violet)" id="gw-tf-mr-txt">' + U.esc(pol.mirror_ratio || 0) + "%</strong></div>" +
                '<input id="gw-tf-mir-ratio" type="range" min="0" max="100" step="5" value="' + U.escAttr(pol.mirror_ratio || 0) + '" class="gw-range"></div>' +
                '<label class="gw-field" style="margin-top:auto"><span class="gw-faint" style="font-size:11px">影子目标集群地址</span>' +
                '<input id="gw-tf-mir-target" class="gw-input mono" value="' + U.escAttr(pol.mirror_target || "") + '" placeholder="http://shadow-cluster.internal:8080"></label></section>';

            var cardCb = '<section class="gw-card gw-stack-md">' +
                '<div class="gw-flex gw-between gw-items-center"><h2 class="gw-sec-title" style="font-size:14px">自适应熔断降级</h2>' +
                '<button type="button" class="gw-switch" id="gw-tf-cb-on" role="switch" aria-checked="' + (pol.cb_enabled ? "true" : "false") + '"><span class="gw-switch-thumb"></span></button></div>' +
                '<p class="gw-muted" style="font-size:12px;line-height:1.6">滑动窗口内监测上游 5xx 错误率，触发阈值后毫秒级熔断并按冷却周期半开探测恢复。</p>' +
                '<div class="gw-grid gw-grid-3">' +
                '<label class="gw-field"><span class="gw-faint" style="font-size:11px">5xx 阈值 (%)</span><input id="gw-tf-cb-err" type="number" min="1" max="100" class="gw-input mono" value="' + U.escAttr(pol.cb_error_pct || 5) + '"></label>' +
                '<label class="gw-field"><span class="gw-faint" style="font-size:11px">最小采样数</span><input id="gw-tf-cb-min" type="number" min="1" class="gw-input mono" value="' + U.escAttr(pol.cb_min_requests || 100) + '"></label>' +
                '<label class="gw-field"><span class="gw-faint" style="font-size:11px">冷却秒数 (s)</span><input id="gw-tf-cb-sec" type="number" min="1" class="gw-input mono" value="' + U.escAttr(pol.cb_break_sec || 30) + '"></label></div>' +
                '<div class="gw-well gw-flex gw-between gw-items-center" style="margin-top:auto;font-size:12.5px">' +
                '<span class="gw-muted">熔断器运行状态</span>' +
                '<span class="gw-pill mono ' + (pol.cb_enabled ? "gw-pill-emerald" : "gw-pill-slate") + '" id="gw-tf-cb-st">' + (pol.cb_enabled ? "CLOSED 正常放行" : "DISABLED 已关闭") + "</span></div></section>";

            container.innerHTML = headHtml + topoCard + '<div class="gw-grid gw-grid-3">' + cardCanary + cardMirror + cardCb + "</div>";

            container.querySelector("#gw-tf-svc-sel").addEventListener("change", function (ev) {
                trafficState.serviceId = ev.target.value;
                self.render(container);
            });

            var collectPayload = function (overrideWeight) {
                var w = typeof overrideWeight === "number" ? overrideWeight : Number(container.querySelector("#gw-tf-weight").value || 0);
                return {
                    service_id: svc.id,
                    stable_version: container.querySelector("#gw-tf-stable").value.trim() || "v1",
                    canary_version: container.querySelector("#gw-tf-canary").value.trim() || "v2-canary",
                    canary_weight: w,
                    header_enabled: container.querySelector("#gw-tf-hdr-on").getAttribute("aria-checked") === "true",
                    header_key: container.querySelector("#gw-tf-hdr-k").value.trim() || "X-Canary",
                    header_value: container.querySelector("#gw-tf-hdr-v").value.trim() || "beta",
                    mirror_enabled: container.querySelector("#gw-tf-mir-on").getAttribute("aria-checked") === "true",
                    mirror_ratio: Number(container.querySelector("#gw-tf-mir-ratio").value || 0),
                    mirror_target: container.querySelector("#gw-tf-mir-target").value.trim(),
                    cb_enabled: container.querySelector("#gw-tf-cb-on").getAttribute("aria-checked") === "true",
                    cb_error_pct: Number(container.querySelector("#gw-tf-cb-err").value || 5),
                    cb_min_requests: Number(container.querySelector("#gw-tf-cb-min").value || 100),
                    cb_break_sec: Number(container.querySelector("#gw-tf-cb-sec").value || 30)
                };
            };

            var syncPreview = function () {
                var p = collectPayload();
                container.querySelector("#gw-tf-wpill").textContent = p.canary_weight + "%";
                container.querySelector("#gw-tf-mr-txt").textContent = p.mirror_ratio + "%";
                container.querySelector("#gw-tf-svg").innerHTML = buildTrafficTopologySvg(p, svc, isBento);
                var cbPill = container.querySelector("#gw-tf-cb-st");
                cbPill.className = "gw-pill mono " + (p.cb_enabled ? "gw-pill-emerald" : "gw-pill-slate");
                cbPill.textContent = p.cb_enabled ? "CLOSED 正常放行" : "DISABLED 已关闭";
                container.querySelectorAll("[data-tf-preset]").forEach(function (b) {
                    var hit = Number(b.getAttribute("data-tf-preset")) === p.canary_weight;
                    b.style.background = hit ? "var(--gw-amber-soft)" : "";
                    b.style.color = hit ? "var(--gw-amber)" : "";
                    b.style.borderColor = hit ? "var(--gw-amber-border)" : "";
                });
            };

            ["#gw-tf-hdr-on", "#gw-tf-mir-on", "#gw-tf-cb-on"].forEach(function (sel) {
                var el = container.querySelector(sel);
                el.addEventListener("click", function () {
                    el.setAttribute("aria-checked", el.getAttribute("aria-checked") === "true" ? "false" : "true");
                    syncPreview();
                });
            });

            ["#gw-tf-weight", "#gw-tf-mir-ratio", "#gw-tf-stable", "#gw-tf-canary", "#gw-tf-hdr-k", "#gw-tf-hdr-v", "#gw-tf-mir-target"].forEach(function (sel) {
                container.querySelector(sel).addEventListener("input", syncPreview);
            });

            container.querySelectorAll("[data-tf-preset]").forEach(function (btn) {
                btn.addEventListener("click", function () {
                    container.querySelector("#gw-tf-weight").value = btn.getAttribute("data-tf-preset");
                    syncPreview();
                });
            });

            var savePolicy = function (overrideWeight, toastMsg) {
                var saveBtn = container.querySelector("#gw-tf-save");
                saveBtn.disabled = true;
                var body = collectPayload(overrideWeight);
                Api.request("/traffic-policies", { method: "POST", body: body }).then(function () {
                    Shell.toast(toastMsg || "流量治理策略已保存并同步数据面", overrideWeight === 0 ? "warn" : "ok");
                    Shell.refreshMeta();
                    Shell.navigate("traffic", null, true);
                }).catch(function (err) {
                    saveBtn.disabled = false;
                    Shell.toast("保存失败：" + err.message, "err");
                });
            };

            container.querySelector("#gw-tf-save").addEventListener("click", function () { savePolicy(); });
            container.querySelector("#gw-tf-q0").addEventListener("click", function () {
                container.querySelector("#gw-tf-weight").value = 0;
                syncPreview();
                savePolicy(0, "已一键回滚至 0% 灰度（100% 稳定流量）");
            });
            container.querySelector("#gw-tf-q100").addEventListener("click", function () {
                container.querySelector("#gw-tf-weight").value = 100;
                syncPreview();
                savePolicy(100, "已一键全量切流至 100% 金丝雀版本");
            });
        }
    });

    /* =====================================================================
     * 5. 插件市场与策略编排视图（Bento 彩色图标玻璃卡 / Porcelain 分类胶囊卡）
     * ===================================================================== */
    var pluginFilter = { category: "all", keyword: "" };
    var PLUGIN_CATS = [
        { k: "all", label: "全部" },
        { k: "traffic", label: "流量控制" },
        { k: "auth", label: "身份认证" },
        { k: "security", label: "安全防护" },
        { k: "transform", label: "协议转换" },
        { k: "observability", label: "可观测性" },
        { k: "ai", label: "AI 网关" }
    ];
    var CAT_COLORS = {
        traffic: "linear-gradient(135deg,#2563eb,#0ea5e9)",
        auth: "linear-gradient(135deg,#7c3aed,#a855f7)",
        security: "linear-gradient(135deg,#e11d48,#f97316)",
        transform: "linear-gradient(135deg,#059669,#14b8a6)",
        observability: "linear-gradient(135deg,#0284c7,#6366f1)",
        ai: "linear-gradient(135deg,#ec4899,#8b5cf6)"
    };
    var CAT_PILL = {
        traffic: "gw-pill-indigo",
        auth: "gw-pill-violet",
        security: "gw-pill-rose",
        transform: "gw-pill-emerald",
        observability: "gw-pill-sky",
        ai: "gw-pill-violet"
    };

    function openPluginModal(plugin, onSaved) {
        var jsonText = JSON.stringify(plugin.config || {}, null, 2);
        Shell.openModal({
            title: "配置插件策略 · " + plugin.plugin_name,
            sub: plugin.plugin_code + " · 修改 JSON 配置并热生效至网关数据面",
            body: '<div class="gw-stack-sm">' +
                '<label class="gw-field"><span class="gw-label">生效作用域标签</span><input id="gw-pl-scope" class="gw-input" value="' + U.escAttr(plugin.scope_label || "全局默认") + '"></label>' +
                '<label class="gw-field"><span class="gw-label">策略配置（JSON 对象）</span><textarea id="gw-pl-json" class="gw-textarea mono" style="min-height:200px">' + U.esc(jsonText) + "</textarea></label></div>",
            footer: '<button type="button" class="gw-btn" id="gw-pl-cancel">取消</button>' +
                '<button type="button" class="gw-btn gw-btn-primary" id="gw-pl-save">保存配置</button>',
            onReady: function (b, f) {
                f.querySelector("#gw-pl-cancel").addEventListener("click", function () { Shell.closeModal(); });
                var btn = f.querySelector("#gw-pl-save");
                btn.addEventListener("click", function () {
                    var parsed;
                    try {
                        parsed = JSON.parse(b.querySelector("#gw-pl-json").value);
                        if (!parsed || typeof parsed !== "object" || Array.isArray(parsed)) {
                            throw new Error("必须为 JSON 对象");
                        }
                    } catch (e) {
                        Shell.toast("JSON 格式不合法：" + e.message, "err");
                        return;
                    }
                    btn.disabled = true;
                    Api.request("/plugins/" + encodeURIComponent(plugin.plugin_code), {
                        method: "POST",
                        body: {
                            enabled: plugin.enabled,
                            scope_label: b.querySelector("#gw-pl-scope").value.trim() || "全局默认",
                            config: parsed
                        }
                    }).then(function () {
                        Shell.closeModal();
                        Shell.toast("插件 " + plugin.plugin_name + " 策略已更新", "ok");
                        Shell.refreshMeta();
                        if (typeof onSaved === "function") onSaved();
                    }).catch(function (err) {
                        btn.disabled = false;
                        Shell.toast("保存失败：" + err.message, "err");
                    });
                });
            }
        });
    }

    Shell.registerView("plugins", {
        mount: function (container, params, seq) {
            var self = this;
            return Api.request("/plugins", { abortKey: "plugins" }).then(function (list) {
                if (seq !== Shell.renderSeq) return;
                State.plugins = Array.isArray(list) ? list : [];
                self.render(container);
            });
        },
        render: function (container) {
            var self = this;
            var isBento = Theme.get() === "bento";
            var kw = pluginFilter.keyword.trim().toLowerCase();
            var enabledCnt = State.plugins.filter(function (p) { return p.enabled; }).length;
            var filtered = State.plugins.filter(function (p) {
                if (pluginFilter.category !== "all" && p.category !== pluginFilter.category) return false;
                if (!kw) return true;
                return (p.plugin_code + " " + p.plugin_name + " " + p.description).toLowerCase().indexOf(kw) !== -1;
            });

            var headHtml = '<div class="gw-page-head">' +
                '<div><h1 class="gw-page-title">插件市场与策略编排</h1>' +
                '<p class="gw-page-sub">轻盈热插拔扩展架构，内置限流、JWT/API Key、OWASP WAF、AI Token 限额与链路追踪插件。</p></div>' +
                '<div class="gw-flex gw-items-center gw-gap-2">' +
                '<span class="gw-pill mono gw-pill-emerald">' + enabledCnt + " / " + State.plugins.length + " 生效中</span>" +
                '<button type="button" class="gw-btn gw-btn-sm" id="gw-pl-refresh">' + Icons.refresh + "刷新</button></div></div>";

            var barHtml = '<div class="gw-card gw-flex gw-wrap gw-between gw-items-center gw-gap-2" style="padding:12px 16px">' +
                '<div class="gw-segmented" style="overflow-x:auto">' +
                PLUGIN_CATS.map(function (c) {
                    return '<button type="button" class="gw-seg-btn' + (pluginFilter.category === c.k ? " active" : "") + '" data-pl-cat="' + c.k + '">' + U.esc(c.label) + "</button>";
                }).join("") + "</div>" +
                '<input id="gw-pl-search" class="gw-input" style="max-width:240px" type="search" value="' + U.escAttr(pluginFilter.keyword) + '" placeholder="搜索插件名称或编码..."></div>';

            var gridHtml = filtered.length === 0
                ? '<div class="gw-empty-box"><p class="gw-muted">当前分类下没有匹配的插件</p></div>'
                : '<div class="gw-grid gw-grid-3">' + filtered.map(function (p) {
                    var grad = CAT_COLORS[p.category] || CAT_COLORS.traffic;
                    var catPill = CAT_PILL[p.category] || "gw-pill-slate";
                    var dimStyle = p.enabled ? "" : "opacity:0.66;";
                    if (isBento) {
                        return '<article class="gw-card gw-card-hover gw-stack-sm" style="' + dimStyle + '">' +
                            '<div class="gw-flex gw-between gw-items-start gw-gap-2">' +
                            '<div class="gw-flex gw-items-center gw-gap-2 gw-min-w-0">' +
                            '<div class="gw-plg-badge mono" style="background:' + grad + '">' + U.esc((p.plugin_code || "PG").slice(0, 2).toUpperCase()) + "</div>" +
                            '<div class="gw-min-w-0"><strong class="gw-truncate" style="display:block;font-size:14px">' + U.esc(p.plugin_name) + "</strong>" +
                            '<span class="mono gw-faint" style="font-size:11px">' + U.esc(p.plugin_code) + "</span></div></div>" +
                            '<button type="button" class="gw-switch" data-pl-toggle="' + U.escAttr(p.plugin_code) + '" role="switch" aria-checked="' + (p.enabled ? "true" : "false") + '"><span class="gw-switch-thumb"></span></button></div>' +
                            '<p class="gw-muted" style="font-size:12px;line-height:1.6;min-height:38px">' + U.esc(p.description) + "</p>" +
                            '<div style="margin-top:auto"><div class="gw-divider" style="margin-bottom:10px"></div>' +
                            '<div class="gw-flex gw-between gw-items-center gw-gap-2" style="font-size:12px">' +
                            '<span class="gw-faint gw-truncate">' + U.esc(p.scope_label || "全局默认") + " · " + U.esc(p.bound_route_count || 0) + " 路由</span>" +
                            '<button type="button" class="gw-btn gw-btn-sm" data-pl-cfg="' + U.escAttr(p.plugin_code) + '">配置 JSON</button></div></div></article>';
                    }
                    return '<article class="gw-card gw-card-hover gw-stack-sm" style="' + dimStyle + '">' +
                        '<div class="gw-flex gw-between gw-items-start gw-gap-2">' +
                        '<div class="gw-min-w-0">' +
                        '<div class="gw-flex gw-items-center gw-gap-1"><strong class="gw-truncate" style="font-size:14px">' + U.esc(p.plugin_name) + "</strong>" +
                        (p.category === "ai" ? '<span class="gw-pill gw-pill-violet" style="font-size:10.5px">AI Native</span>' : "") + "</div>" +
                        '<div class="gw-flex gw-items-center gw-gap-1" style="margin-top:4px">' +
                        '<span class="mono gw-faint" style="font-size:11px">' + U.esc(p.plugin_code) + "</span>" +
                        '<span class="gw-pill ' + catPill + '" style="font-size:10.5px">' + U.esc(p.category) + "</span></div></div>" +
                        '<button type="button" class="gw-switch" data-pl-toggle="' + U.escAttr(p.plugin_code) + '" role="switch" aria-checked="' + (p.enabled ? "true" : "false") + '"><span class="gw-switch-thumb"></span></button></div>' +
                        '<p class="gw-muted" style="font-size:12px;line-height:1.6;min-height:38px">' + U.esc(p.description) + "</p>" +
                        '<div style="margin-top:auto"><div class="gw-divider" style="margin-bottom:10px"></div>' +
                        '<div class="gw-flex gw-between gw-items-center gw-gap-2" style="font-size:12px">' +
                        '<span class="gw-faint gw-truncate">生效域：' + U.esc(p.scope_label || "全局默认") + " · " + U.esc(p.bound_route_count || 0) + " 路由</span>" +
                        '<button type="button" class="gw-btn gw-btn-sm" data-pl-cfg="' + U.escAttr(p.plugin_code) + '">配置策略</button></div></div></article>';
                }).join("") + "</div>";

            container.innerHTML = headHtml + barHtml + gridHtml;

            var reload = function () { Shell.navigate("plugins", null, true); };
            container.querySelector("#gw-pl-refresh").addEventListener("click", reload);
            var sInp = container.querySelector("#gw-pl-search");
            sInp.addEventListener("input", function () {
                pluginFilter.keyword = sInp.value;
                self.render(container);
                var f = container.querySelector("#gw-pl-search");
                if (f) { f.focus(); f.setSelectionRange(f.value.length, f.value.length); }
            });
            container.querySelectorAll("[data-pl-cat]").forEach(function (btn) {
                btn.addEventListener("click", function () {
                    pluginFilter.category = btn.getAttribute("data-pl-cat");
                    self.render(container);
                });
            });
            container.querySelectorAll("[data-pl-toggle]").forEach(function (sw) {
                sw.addEventListener("click", function () {
                    var code = sw.getAttribute("data-pl-toggle");
                    var next = sw.getAttribute("aria-checked") !== "true";
                    Api.request("/plugins/" + encodeURIComponent(code), {
                        method: "POST",
                        body: { enabled: next }
                    }).then(function () {
                        Shell.toast(code + (next ? " 已启用" : " 已停用"), "ok");
                        Shell.refreshMeta();
                        reload();
                    }).catch(function (err) { Shell.toast("更新失败：" + err.message, "err"); });
                });
            });
            container.querySelectorAll("[data-pl-cfg]").forEach(function (btn) {
                btn.addEventListener("click", function () {
                    var code = btn.getAttribute("data-pl-cfg");
                    var plugin = State.plugins.find(function (x) { return x.plugin_code === code; });
                    if (plugin) openPluginModal(plugin, reload);
                });
            });
        }
    });

    /* =====================================================================
     * 6. 安全中心（TLS/mTLS 证书明片 · API 消费者 3 列凭证卡 · WAF 黑白名单）
     * ===================================================================== */
    var securityState = { tab: "certs", revealKeys: {} };

    function openCreateCertModal(onSaved) {
        Shell.openModal({
            title: "签发 / 导入 TLS 证书",
            sub: "配置边缘域名 SNI 证书、TLS 版本与 mTLS 双向认证策略",
            body: '<div class="gw-stack-sm">' +
                '<div class="gw-grid gw-grid-2">' +
                '<label class="gw-field"><span class="gw-label">绑定域名 *</span><input id="gw-c-dom" class="gw-input mono" placeholder="*.api.example.com"></label>' +
                '<label class="gw-field"><span class="gw-label">签发机构</span><input id="gw-c-iss" class="gw-input" value="Let\'s Encrypt ACME"></label></div>' +
                '<div class="gw-grid gw-grid-2">' +
                '<label class="gw-field"><span class="gw-label">最低 TLS 版本</span><select id="gw-c-ver" class="gw-select"><option>TLS 1.3</option><option>TLS 1.2</option></select></label>' +
                '<label class="gw-field"><span class="gw-label">有效期（天）</span><input id="gw-c-days" type="number" min="1" max="3650" class="gw-input mono" value="90"></label></div>' +
                '<label class="gw-field"><span class="gw-label">证书 PEM（可选）</span><textarea id="gw-c-pem" class="gw-textarea mono" placeholder="-----BEGIN CERTIFICATE-----"></textarea></label></div>',
            footer: '<button type="button" class="gw-btn" id="gw-c-cancel">取消</button>' +
                '<button type="button" class="gw-btn gw-btn-primary" id="gw-c-save">签发证书</button>',
            onReady: function (b, f) {
                f.querySelector("#gw-c-cancel").addEventListener("click", function () { Shell.closeModal(); });
                var btn = f.querySelector("#gw-c-save");
                btn.addEventListener("click", function () {
                    btn.disabled = true;
                    Api.request("/security/certs", {
                        method: "POST",
                        body: {
                            domain: b.querySelector("#gw-c-dom").value.trim(),
                            issuer: b.querySelector("#gw-c-iss").value.trim() || "Let's Encrypt ACME",
                            tls_version: b.querySelector("#gw-c-ver").value,
                            validity_days: Number(b.querySelector("#gw-c-days").value || 90),
                            cert_pem: b.querySelector("#gw-c-pem").value.trim() || null
                        }
                    }).then(function () {
                        Shell.closeModal();
                        Shell.toast("TLS 证书已录入", "ok");
                        Shell.refreshMeta();
                        if (typeof onSaved === "function") onSaved();
                    }).catch(function (err) {
                        btn.disabled = false;
                        Shell.toast("保存失败：" + err.message, "err");
                    });
                });
            }
        });
    }

    function openCreateConsumerModal(onSaved) {
        Shell.openModal({
            title: "创建 API 消费者与凭证",
            sub: "系统将自动签发高熵 API Key 并同步至数据面鉴权缓存",
            body: '<div class="gw-stack-sm">' +
                '<div class="gw-grid gw-grid-2">' +
                '<label class="gw-field"><span class="gw-label">消费者标识 *</span><input id="gw-co-name" class="gw-input mono" placeholder="mobile-app-ios"></label>' +
                '<label class="gw-field"><span class="gw-label">配额等级</span><select id="gw-co-tier" class="gw-select"><option>Standard</option><option>Pro</option><option>Enterprise</option></select></label></div>' +
                '<div class="gw-grid gw-grid-2">' +
                '<label class="gw-field"><span class="gw-label">每分钟配额（RPM）</span><input id="gw-co-rpm" type="number" min="1" class="gw-input mono" value="3000"></label>' +
                '<label class="gw-field"><span class="gw-label">ACL 分组（逗号分隔）</span><input id="gw-co-acl" class="gw-input mono" value="public,orders" placeholder="orders,payments"></label></div></div>',
            footer: '<button type="button" class="gw-btn" id="gw-co-cancel">取消</button>' +
                '<button type="button" class="gw-btn gw-btn-primary" id="gw-co-save">签发凭证</button>',
            onReady: function (b, f) {
                f.querySelector("#gw-co-cancel").addEventListener("click", function () { Shell.closeModal(); });
                var btn = f.querySelector("#gw-co-save");
                btn.addEventListener("click", function () {
                    btn.disabled = true;
                    var acls = b.querySelector("#gw-co-acl").value.split(",").map(function (x) { return x.trim(); }).filter(Boolean);
                    Api.request("/security/consumers", {
                        method: "POST",
                        body: {
                            consumer_name: b.querySelector("#gw-co-name").value.trim(),
                            tier: b.querySelector("#gw-co-tier").value,
                            rpm_limit: Number(b.querySelector("#gw-co-rpm").value || 3000),
                            acl_groups: acls
                        }
                    }).then(function () {
                        Shell.closeModal();
                        Shell.toast("API 消费者已创建并签发密钥", "ok");
                        Shell.refreshMeta();
                        if (typeof onSaved === "function") onSaved();
                    }).catch(function (err) {
                        btn.disabled = false;
                        Shell.toast("创建失败：" + err.message, "err");
                    });
                });
            }
        });
    }

    Shell.registerView("security", {
        mount: function (container, params, seq) {
            var self = this;
            var reqs = [
                Api.request("/security/certs", { abortKey: "sec-certs" }),
                Api.request("/security/consumers", { abortKey: "sec-consumers" }),
                Api.request("/security/ip-rules", { abortKey: "sec-ip" })
            ];
            if (!State.plugins || State.plugins.length === 0) {
                reqs.push(Api.request("/plugins", { abortKey: "sec-plg" }).catch(function () { return []; }));
            }
            return Promise.all(reqs).then(function (res) {
                if (seq !== Shell.renderSeq) return;
                if (Array.isArray(res[3]) && res[3].length > 0) State.plugins = res[3];
                self.render(container, res[0] || [], res[1] || [], res[2] || []);
            });
        },
        render: function (container, certs, consumers, ipRules) {
            var self = this;
            var reload = function () { Shell.navigate("security", null, true); };

            var headHtml = '<div class="gw-page-head">' +
                '<div><h1 class="gw-page-title">安全、TLS 证书与消费者中心</h1>' +
                '<p class="gw-page-sub">ACME 自动续签证书明片、消费者 API Key 轮换与边缘 WAF 拦截规则统一托管。</p></div>' +
                '<div class="gw-segmented">' +
                [{ k: "certs", t: "TLS 证书 (" + certs.length + ")" }, { k: "consumers", t: "API 消费者 (" + consumers.length + ")" }, { k: "ip", t: "WAF 黑白名单 (" + ipRules.length + ")" }].map(function (t) {
                    return '<button type="button" class="gw-seg-btn' + (securityState.tab === t.k ? " active" : "") + '" data-sec-tab="' + t.k + '">' + U.esc(t.t) + "</button>";
                }).join("") + "</div></div>";

            var bodyHtml = "";
            if (securityState.tab === "certs") {
                var warnCnt = certs.filter(function (c) { return Number(c.remaining_days || 0) <= 30; }).length;
                var certBanner = '<div class="gw-flex gw-wrap gw-between gw-items-center gw-gap-2">' +
                    '<span class="gw-pill ' + (warnCnt > 0 ? "gw-pill-amber" : "gw-pill-emerald") + '">' +
                    (warnCnt > 0 ? ("关注：" + warnCnt + " 张证书即将到期或已过期") : "全部 SNI 证书均在安全有效期内") + "</span>" +
                    '<button type="button" class="gw-btn gw-btn-primary" id="gw-sec-add-cert">' + Icons.plus + "ACME 签发 / 导入证书</button></div>";

                var certCards = certs.length === 0
                    ? '<div class="gw-empty-box"><div style="font-weight:650">暂无托管 TLS 证书</div><p class="gw-muted">录入域名证书后可监控到期预警并开启 mTLS 双向校验。</p></div>'
                    : '<div class="gw-grid gw-grid-2">' + certs.map(function (c) {
                        var rem = Number(c.remaining_days || 0);
                        var pct = Math.max(4, Math.min(100, (rem / Math.max(1, Number(c.validity_days || 90))) * 100));
                        var pillCls = rem <= 0 ? "gw-pill-rose" : (rem <= 30 ? "gw-pill-amber" : "gw-pill-emerald");
                        var barCls = rem <= 0 ? "pink" : (rem <= 30 ? "orange" : "teal");
                        var remTxt = rem <= 0 ? ("已过期 " + Math.abs(rem) + " 天") : ("剩余 " + rem + " 天");
                        return '<article class="gw-card gw-card-hover gw-stack-md">' +
                            '<div class="gw-flex gw-between gw-items-start gw-gap-2">' +
                            '<div class="gw-min-w-0"><strong class="mono gw-truncate" style="display:block;font-size:15.5px">' + U.esc(c.domain) + "</strong>" +
                            '<span class="gw-muted" style="font-size:12px">' + U.esc(c.issuer) + " · " + U.esc(c.tls_version) + " · 绑定 " + U.esc(c.matched_route_count || 0) + " 条路由</span></div>" +
                            '<span class="gw-pill mono ' + pillCls + '">' + remTxt + "</span></div>" +
                            '<div class="gw-progress"><div class="gw-progress-bar ' + barCls + '" style="width:' + pct.toFixed(0) + '%"></div></div>' +
                            '<div class="gw-divider"></div>' +
                            '<div class="gw-flex gw-between gw-items-center gw-gap-2" style="font-size:12px">' +
                            '<div class="gw-flex gw-items-center gw-gap-2"><span class="gw-muted">mTLS 双向认证</span>' +
                            '<button type="button" class="gw-switch" data-cert-mtls="' + U.escAttr(c.id) + '" role="switch" aria-checked="' + (c.mtls_enabled ? "true" : "false") + '"><span class="gw-switch-thumb"></span></button></div>' +
                            '<div class="gw-flex gw-gap-1"><button type="button" class="gw-btn gw-btn-sm" data-cert-renew="' + U.escAttr(c.id) + '">' + Icons.refresh + "ACME 续签</button>" +
                            '<button type="button" class="gw-btn gw-btn-sm gw-btn-danger" data-cert-del="' + U.escAttr(c.id) + '">' + Icons.trash + "</button></div></div></article>";
                    }).join("") + "</div>";
                bodyHtml = certBanner + certCards;
            } else if (securityState.tab === "consumers") {
                var consumerCards = consumers.length === 0
                    ? '<div class="gw-empty-box"><div style="font-weight:650">暂无 API 消费者</div><p class="gw-muted">创建消费者后即可使用 X-API-Key 接入网关鉴权与 RPM 限流。</p></div>'
                    : '<div class="gw-grid gw-grid-3">' + consumers.map(function (co) {
                        var revealed = !!securityState.revealKeys[co.id];
                        var rawKey = co.api_key || "";
                        var masked = rawKey.length > 10 ? (rawKey.slice(0, 8) + "••••••••" + rawKey.slice(-4)) : "••••••••";
                        var tierCls = co.tier === "Enterprise" ? "gw-pill-violet" : (co.tier === "Pro" ? "gw-pill-indigo" : "gw-pill-slate");
                        var used = Math.min(100, Number(co.used_pct || 0));
                        return '<article class="gw-card gw-card-hover gw-stack-md">' +
                            '<div class="gw-flex gw-between gw-items-center gw-gap-2">' +
                            '<strong class="mono gw-truncate" style="font-size:15px">' + U.esc(co.consumer_name) + "</strong>" +
                            '<span class="gw-pill ' + tierCls + '">' + U.esc(co.tier) + "</span></div>" +
                            '<div class="gw-well gw-stack-sm" style="gap:6px;padding:12px">' +
                            '<div class="gw-flex gw-between gw-items-center" style="font-size:11.5px"><span class="gw-faint">API Key 密钥</span>' +
                            '<div class="gw-flex gw-items-center gw-gap-2">' +
                            '<button type="button" class="gw-link-btn" style="font-size:11.5px" data-co-eye="' + U.escAttr(co.id) + '">' + (revealed ? "隐藏" : "明文查看") + "</button>" +
                            '<button type="button" class="gw-link-btn" style="font-size:11.5px" data-co-copy="' + U.escAttr(rawKey) + '">复制</button></div></div>' +
                            '<div class="mono gw-truncate" style="font-size:12px;font-weight:650">' + U.esc(revealed ? rawKey : masked) + "</div></div>" +
                            '<div class="gw-stack-sm" style="gap:6px"><div class="gw-flex gw-between" style="font-size:12px">' +
                            '<span class="gw-muted">' + U.fmtNum(co.rpm_limit || 0) + " RPM 配额</span>" +
                            '<strong class="mono" style="color:' + (used > 80 ? "var(--gw-amber)" : "var(--gw-ink)") + '">' + used + "%</strong></div>" +
                            '<div class="gw-progress"><div class="gw-progress-bar ' + (used > 80 ? "orange" : "violet") + '" style="width:' + used + '%"></div></div></div>' +
                            '<div style="margin-top:auto"><div class="gw-divider" style="margin-bottom:10px"></div>' +
                            '<div class="gw-flex gw-between gw-items-center gw-gap-2">' +
                            '<div class="gw-flex gw-wrap gw-gap-1">' + (co.acl_groups || []).map(function (g) { return '<span class="gw-pill gw-pill-slate" style="font-size:11px">' + U.esc(g) + "</span>"; }).join("") + "</div>" +
                            '<div class="gw-flex gw-gap-1"><button type="button" class="gw-btn gw-btn-sm" data-co-rot="' + U.escAttr(co.id) + '">轮换密钥</button>' +
                            '<button type="button" class="gw-btn gw-btn-sm gw-btn-danger" data-co-del="' + U.escAttr(co.id) + '">' + Icons.trash + "</button></div></div></div></article>";
                    }).join("") + "</div>";
                bodyHtml = '<div class="gw-flex gw-end"><button type="button" class="gw-btn gw-btn-primary" id="gw-sec-add-co">' + Icons.plus + "创建 API 消费者</button></div>" + consumerCards;
            } else {
                var totalHits = ipRules.reduce(function (s, r) { return s + Number(r.hit_count || 0); }, 0);
                var wafHits = Number((State.overview && State.overview.waf_blocked_count) || 0);
                var denyCnt = ipRules.filter(function (r) { return String(r.action).toUpperCase() === "DENY"; }).length;
                var allowCnt = ipRules.length - denyCnt;
                var wafPlg = (State.plugins || []).find(function (p) { return p.plugin_code === "waf-protect"; });
                var wafOn = wafPlg ? !!wafPlg.enabled : true;

                var topMetrics = '<div class="gw-grid gw-grid-3">' +
                    '<div class="gw-card gw-stack-sm">' +
                    '<div class="gw-kpi-label">边缘 WAF / IP 规则命中</div>' +
                    '<div class="gw-kpi-value mono" style="color:var(--gw-rose)">' + U.fmtNum(totalHits + wafHits) + "</div>" +
                    '<div class="gw-faint" style="font-size:12px">封禁规则 ' + denyCnt + " 条 · 放行白名单 " + allowCnt + " 条</div></div>" +
                    '<div class="gw-card gw-stack-sm">' +
                    '<div class="gw-kpi-label">OWASP CRS 4.0 防护引擎</div>' +
                    '<div style="font-size:18px;font-weight:750;margin-top:4px;color:' + (wafOn ? "var(--gw-emerald)" : "var(--gw-amber)") + '">' +
                    (wafOn ? "Block 实时拦截模式" : "Detection / 未启用") + "</div>" +
                    '<div class="gw-faint" style="font-size:12px">SQLi · XSS · 路径遍历边缘零延迟检测</div></div>' +
                    '<div class="gw-card gw-stack-sm">' +
                    '<div class="gw-kpi-label">应急添加 IP / CIDR 规则</div>' +
                    '<div class="gw-flex gw-gap-1"><input id="gw-ip-cidr" class="gw-input mono" style="flex:1;min-width:0" placeholder="198.51.100.8/32">' +
                    '<select id="gw-ip-action" class="gw-select" style="width:94px"><option value="DENY">封禁</option><option value="ALLOW">放行</option></select></div>' +
                    '<div class="gw-flex gw-gap-1"><input id="gw-ip-reason" class="gw-input" style="flex:1;min-width:0" placeholder="备注：高频扫描封禁 / 办公网白名单">' +
                    '<button type="button" class="gw-btn gw-btn-primary gw-btn-sm" id="gw-ip-add" style="flex-shrink:0">添加</button></div></div></div>';

                var ipList = ipRules.length === 0
                    ? '<div class="gw-empty-box"><div style="font-weight:650">暂无 IP 黑白名单规则</div><p class="gw-muted">在上方输入 IPv4 地址或 CIDR 网段即可实时下发边缘访问控制。</p></div>'
                    : '<div class="gw-grid gw-grid-3">' + ipRules.map(function (r) {
                        var isDeny = String(r.action).toUpperCase() === "DENY";
                        return '<article class="gw-card gw-card-hover gw-stack-sm">' +
                            '<div class="gw-flex gw-between gw-items-start gw-gap-2">' +
                            '<strong class="mono gw-truncate" style="font-size:14.5px">' + U.esc(r.cidr) + "</strong>" +
                            '<span class="gw-pill mono ' + (isDeny ? "gw-pill-rose" : "gw-pill-emerald") + '">' + U.esc(r.action) + "</span></div>" +
                            '<div class="gw-muted" style="font-size:12.5px;min-height:32px">' + U.esc(r.reason || (isDeny ? "边缘封禁策略" : "白名单放行")) + "</div>" +
                            '<div style="margin-top:auto"><div class="gw-divider" style="margin-bottom:8px"></div>' +
                            '<div class="gw-flex gw-between gw-items-center" style="font-size:12px">' +
                            '<span class="mono gw-faint">命中 ' + U.fmtNum(r.hit_count || 0) + " 次</span>" +
                            '<button type="button" class="gw-link-btn" style="color:var(--gw-rose);font-size:12px" data-ip-del="' + U.escAttr(r.id) + '">移除规则</button></div></div></article>';
                    }).join("") + "</div>";

                bodyHtml = topMetrics + ipList;
            }

            container.innerHTML = headHtml + bodyHtml;

            container.querySelectorAll("[data-sec-tab]").forEach(function (btn) {
                btn.addEventListener("click", function () {
                    securityState.tab = btn.getAttribute("data-sec-tab");
                    self.render(container, certs, consumers, ipRules);
                });
            });

            if (securityState.tab === "certs") {
                container.querySelector("#gw-sec-add-cert").addEventListener("click", function () { openCreateCertModal(reload); });
                container.querySelectorAll("[data-cert-mtls]").forEach(function (sw) {
                    sw.addEventListener("click", function () {
                        var id = sw.getAttribute("data-cert-mtls");
                        var next = sw.getAttribute("aria-checked") !== "true";
                        Api.request("/security/certs/" + id + "/mtls", { method: "POST", body: { mtls_enabled: next } }).then(function () {
                            Shell.toast(next ? "已开启 mTLS 双向认证" : "已关闭 mTLS 双向认证", "ok");
                            reload();
                        }).catch(function (err) { Shell.toast("操作失败：" + err.message, "err"); });
                    });
                });
                container.querySelectorAll("[data-cert-renew]").forEach(function (btn) {
                    btn.addEventListener("click", function () {
                        Api.request("/security/certs/" + btn.getAttribute("data-cert-renew") + "/renew", { method: "POST" }).then(function () {
                            Shell.toast("ACME 证书已自动续签 90 天", "ok");
                            reload();
                        }).catch(function (err) { Shell.toast("续签失败：" + err.message, "err"); });
                    });
                });
                container.querySelectorAll("[data-cert-del]").forEach(function (btn) {
                    btn.addEventListener("click", function () {
                        Shell.confirmDanger("删除 TLS 证书", "确认移除该 TLS 证书？", "确认删除").then(function (yes) {
                            if (!yes) return;
                            Api.request("/security/certs/" + btn.getAttribute("data-cert-del"), { method: "DELETE" }).then(function () {
                                Shell.toast("证书已删除", "ok");
                                reload();
                            }).catch(function (err) { Shell.toast("删除失败：" + err.message, "err"); });
                        });
                    });
                });
            } else if (securityState.tab === "consumers") {
                container.querySelector("#gw-sec-add-co").addEventListener("click", function () { openCreateConsumerModal(reload); });
                container.querySelectorAll("[data-co-eye]").forEach(function (btn) {
                    btn.addEventListener("click", function () {
                        var id = btn.getAttribute("data-co-eye");
                        securityState.revealKeys[id] = !securityState.revealKeys[id];
                        self.render(container, certs, consumers, ipRules);
                    });
                });
                container.querySelectorAll("[data-co-copy]").forEach(function (btn) {
                    btn.addEventListener("click", function () {
                        U.copyText(btn.getAttribute("data-co-copy")).then(function (ok) {
                            Shell.toast(ok ? "API Key 已复制" : "复制失败", ok ? "ok" : "warn");
                        });
                    });
                });
                container.querySelectorAll("[data-co-rot]").forEach(function (btn) {
                    btn.addEventListener("click", function () {
                        Shell.confirmDanger("轮换 API Key", "轮换后旧密钥将立即失效，确认继续？", "确认轮换").then(function (yes) {
                            if (!yes) return;
                            Api.request("/security/consumers/" + btn.getAttribute("data-co-rot") + "/rotate", { method: "POST" }).then(function () {
                                Shell.toast("已生成新 API Key 并推送数据面", "ok");
                                reload();
                            }).catch(function (err) { Shell.toast("轮换失败：" + err.message, "err"); });
                        });
                    });
                });
                container.querySelectorAll("[data-co-del]").forEach(function (btn) {
                    btn.addEventListener("click", function () {
                        Shell.confirmDanger("删除消费者", "确认吊销并删除该消费者凭证？", "确认删除").then(function (yes) {
                            if (!yes) return;
                            Api.request("/security/consumers/" + btn.getAttribute("data-co-del"), { method: "DELETE" }).then(function () {
                                Shell.toast("消费者已删除", "ok");
                                reload();
                            }).catch(function (err) { Shell.toast("删除失败：" + err.message, "err"); });
                        });
                    });
                });
            } else {
                container.querySelector("#gw-ip-add").addEventListener("click", function () {
                    var cidr = container.querySelector("#gw-ip-cidr").value.trim();
                    if (!cidr) { Shell.toast("请输入 IP 或 CIDR", "warn"); return; }
                    Api.request("/security/ip-rules", {
                        method: "POST",
                        body: {
                            cidr: cidr,
                            action: container.querySelector("#gw-ip-action").value,
                            reason: container.querySelector("#gw-ip-reason").value.trim()
                        }
                    }).then(function () {
                        Shell.toast("IP 规则已下发生效", "ok");
                        Shell.refreshMeta();
                        reload();
                    }).catch(function (err) { Shell.toast("添加失败：" + err.message, "err"); });
                });
                container.querySelectorAll("[data-ip-del]").forEach(function (btn) {
                    btn.addEventListener("click", function () {
                        Api.request("/security/ip-rules/" + btn.getAttribute("data-ip-del"), { method: "DELETE" }).then(function () {
                            Shell.toast("IP 规则已移除", "ok");
                            Shell.refreshMeta();
                            reload();
                        }).catch(function (err) { Shell.toast("删除失败：" + err.message, "err"); });
                    });
                });
            }
        }
    });

    /* =====================================================================
     * 7. 实时访问日志与 Trace 甘特瀑布图视图（独立事件卡片流 + 粘性彩色瀑布图）
     * ===================================================================== */
    var logState = { status: "", keyword: "", live: true, selectedId: null };

    function pickSpanBarClass(name, idx, total) {
        var n = String(name || "");
        if (/拦截|超时|502|503|403|401|429|拒绝|失败|异常/i.test(n)) return "pink";
        if (/上游|转发|Upstream|代理|响应/i.test(n) || (total >= 3 && idx === total - 2)) return "violet";
        return "teal";
    }

    Shell.registerView("logs", {
        mount: function (container, params, seq) {
            var self = this;
            var fetchLogs = function (abortKey) {
                var qs = "?limit=80" + (logState.status ? "&status=" + encodeURIComponent(logState.status) : "") +
                    (logState.keyword ? "&keyword=" + encodeURIComponent(logState.keyword) : "");
                return Api.request("/logs" + qs, { abortKey: abortKey });
            };
            return fetchLogs("logs").then(function (list) {
                if (seq !== Shell.renderSeq) return;
                self.render(container, Array.isArray(list) ? list : [], seq);
                if (logState.live) {
                    Shell.every(function () {
                        if (State.view !== "logs" || seq !== Shell.renderSeq) return;
                        fetchLogs("logs-poll").then(function (fresh) {
                            if (seq !== Shell.renderSeq || !Array.isArray(fresh)) return;
                            self.render(container, fresh, seq);
                        }).catch(function () {});
                    }, 6000);
                }
            });
        },
        render: function (container, logs, seq) {
            var self = this;
            var current = logs.find(function (l) { return l.id === logState.selectedId; }) || logs[0] || null;
            if (current) logState.selectedId = current.id;

            var headHtml = '<div class="gw-page-head">' +
                '<div><h1 class="gw-page-title">实时访问日志与分布式链路瀑布</h1>' +
                '<p class="gw-page-sub">以独立事件卡片流定位异常请求，右侧实时拆解边缘各插件与上游阶段耗时。</p></div>' +
                '<div class="gw-flex gw-items-center gw-gap-2">' +
                '<div class="gw-live-chip"><span class="gw-live-dot' + (logState.live ? "" : " offline") + '"></span>' +
                '<span>实时日志流</span>' +
                '<button type="button" class="gw-switch" id="gw-lg-live" role="switch" aria-checked="' + (logState.live ? "true" : "false") + '"><span class="gw-switch-thumb"></span></button></div>' +
                '<button type="button" class="gw-btn gw-btn-sm" id="gw-lg-refresh">' + Icons.refresh + "刷新</button></div></div>";

            var barHtml = '<div class="gw-card gw-flex gw-wrap gw-between gw-items-center gw-gap-2" style="padding:12px 16px">' +
                '<div class="gw-flex gw-items-center gw-gap-2" style="flex:1;min-width:240px">' +
                '<input id="gw-lg-kw" class="gw-input mono" style="max-width:340px" type="search" value="' + U.escAttr(logState.keyword) + '" placeholder="按 TraceID、路径、路由、源 IP 检索...">' +
                '<button type="button" class="gw-btn gw-btn-sm gw-btn-primary" id="gw-lg-search-btn">检索</button></div>' +
                '<div class="gw-segmented">' +
                [{ k: "", t: "全部" }, { k: "2xx", t: "2xx 成功" }, { k: "4xx", t: "4xx 拦截" }, { k: "5xx", t: "5xx 异常" }].map(function (s) {
                    return '<button type="button" class="gw-seg-btn' + (logState.status === s.k ? " active" : "") + '" data-lg-st="' + s.k + '">' + s.t + "</button>";
                }).join("") + "</div></div>";

            var bodyHtml = "";
            if (logs.length === 0) {
                bodyHtml = '<div class="gw-empty-box"><div style="font-weight:650">当前条件下暂无访问日志</div>' +
                    '<p class="gw-muted">待数据面收到真实代理请求后，此处将实时展示带 Trace 甘特瀑布图的访问流。</p>' +
                    '<button type="button" class="gw-btn gw-btn-primary" id="gw-lg-go-dbg">前往沙箱发起探测</button></div>';
            } else {
                var rowsHtml = logs.map(function (l) {
                    var active = current && current.id === l.id;
                    var durColor = Number(l.duration_ms || 0) > 500 ? "color:var(--gw-rose)" : "color:var(--gw-ink)";
                    return '<article class="gw-card ' + (active ? "gw-card-selected" : "gw-card-hover") + '" data-lg-pick="' + U.escAttr(l.id) + '" style="padding:14px 16px;cursor:pointer">' +
                        '<div class="gw-flex gw-between gw-items-center gw-gap-2">' +
                        '<div class="gw-flex gw-items-center gw-gap-2 gw-min-w-0">' + U.statusBadge(l.status) + U.methodBadge(l.method) +
                        '<span class="mono gw-truncate" style="font-size:12px;font-weight:650">' + U.esc(l.path) + "</span></div>" +
                        '<span class="mono" style="font-size:12px;font-weight:700;flex-shrink:0;' + durColor + '">' + U.esc(l.duration_ms) + " ms</span></div>" +
                        '<div class="gw-flex gw-between gw-items-center gw-gap-2 mono gw-faint" style="font-size:11.5px;margin-top:8px">' +
                        '<span class="gw-truncate">' + U.esc(l.host || "-") + " · " + U.esc(l.consumer || "anonymous") + " · " + U.esc(l.client_ip || "-") + "</span>" +
                        '<span style="flex-shrink:0">' + U.esc(l.time_text || "-") + "</span></div></article>";
                }).join("");

                var spans = Array.isArray(current.spans) ? current.spans : [];
                var spanSum = spans.reduce(function (acc, sp) { return acc + Number(sp.duration_ms || 0); }, 0);
                var totalDur = Math.max(1, spanSum || Number(current.duration_ms || 1));
                var acc = 0;
                var waterfallHtml = spans.length === 0
                    ? '<div class="gw-muted" style="font-size:12px">暂无阶段 Span 明细</div>'
                    : '<div class="gw-stack-sm" style="gap:12px">' + spans.map(function (sp, idx) {
                        var leftPct = Math.min(92, (acc / totalDur) * 100);
                        var widthPct = Math.max(5, Math.min(100 - leftPct, (Number(sp.duration_ms || 0) / totalDur) * 100));
                        acc += Number(sp.duration_ms || 0);
                        var barCls = pickSpanBarClass(sp.name, idx, spans.length);
                        return '<div class="gw-stack-sm" style="gap:5px">' +
                            '<div class="gw-flex gw-between" style="font-size:12px"><span style="font-weight:550">' + U.esc(sp.name) + '</span><strong class="mono gw-muted">' + U.esc(sp.duration_ms) + " ms</strong></div>" +
                            '<div class="gw-progress" style="position:relative;height:9px">' +
                            '<div class="gw-progress-bar ' + barCls + '" style="position:absolute;top:0;left:' + leftPct.toFixed(1) + '%;width:' + widthPct.toFixed(1) + '%"></div></div></div>';
                    }).join("") + "</div>";

                var detailHtml = '<div class="gw-card gw-sticky-card gw-stack-md">' +
                    '<div class="gw-flex gw-between gw-items-start gw-gap-2">' +
                    '<div class="gw-min-w-0">' +
                    '<div class="gw-flex gw-items-center gw-gap-2"><h3 class="gw-sec-title" style="font-size:15px">Trace 耗时瀑布</h3>' + U.statusBadge(current.status) + "</div>" +
                    '<div class="mono gw-faint" style="font-size:11.5px;margin-top:4px;word-break:break-all">' + U.esc(current.trace_id || "-") + "</div></div>" +
                    '<button type="button" class="gw-btn gw-btn-sm gw-btn-primary" id="gw-lg-replay" style="flex-shrink:0">' + Icons.debugger + "沙箱重放</button></div>" +
                    '<div class="gw-divider"></div>' +
                    '<div class="gw-grid gw-grid-2" style="font-size:12px">' +
                    '<div class="gw-well" style="padding:10px 12px"><span class="gw-faint" style="display:block;font-size:11px">目标上游 / 路由</span>' +
                    '<strong class="mono gw-truncate" style="display:block;margin-top:3px">' + U.esc(current.upstream || "-") + "</strong>" +
                    '<span class="mono gw-faint gw-truncate" style="display:block;font-size:11px;margin-top:2px">' + U.esc(current.route_id || "-") + "</span></div>" +
                    '<div class="gw-well" style="padding:10px 12px"><span class="gw-faint" style="display:block;font-size:11px">总耗时 / 来源 IP</span>' +
                    '<strong class="mono gw-truncate" style="display:block;margin-top:3px">' + U.esc(current.duration_ms) + "ms · " + U.esc(current.client_ip || "-") + "</strong>" +
                    '<span class="mono gw-faint gw-truncate" style="display:block;font-size:11px;margin-top:2px">' + U.esc(current.consumer || "anonymous") + "</span></div></div>" +
                    waterfallHtml + "</div>";

                bodyHtml = '<div class="gw-grid gw-grid-12">' +
                    '<div class="gw-col-7 gw-stack-sm" style="max-height:660px;overflow-y:auto;padding:2px">' + rowsHtml + "</div>" +
                    '<div class="gw-col-5">' + detailHtml + "</div></div>";
            }

            container.innerHTML = headHtml + barHtml + bodyHtml;

            var reload = function () { Shell.navigate("logs", null, true); };
            container.querySelector("#gw-lg-refresh").addEventListener("click", reload);
            container.querySelector("#gw-lg-live").addEventListener("click", function () {
                logState.live = !logState.live;
                reload();
            });
            container.querySelectorAll("[data-lg-st]").forEach(function (btn) {
                btn.addEventListener("click", function () {
                    logState.status = btn.getAttribute("data-lg-st");
                    reload();
                });
            });
            var runKw = function () {
                logState.keyword = container.querySelector("#gw-lg-kw").value.trim();
                reload();
            };
            container.querySelector("#gw-lg-search-btn").addEventListener("click", runKw);
            container.querySelector("#gw-lg-kw").addEventListener("keydown", function (ev) { if (ev.key === "Enter") runKw(); });

            var goDbg = container.querySelector("#gw-lg-go-dbg");
            if (goDbg) goDbg.addEventListener("click", function () { Shell.navigate("debugger"); });

            container.querySelectorAll("[data-lg-pick]").forEach(function (card) {
                card.addEventListener("click", function () {
                    logState.selectedId = card.getAttribute("data-lg-pick");
                    self.render(container, logs, seq);
                });
            });
            var replayBtn = container.querySelector("#gw-lg-replay");
            if (replayBtn && current) {
                replayBtn.addEventListener("click", function () {
                    Shell.navigate("debugger", {
                        preset: {
                            method: current.method,
                            host: current.host,
                            path: current.path,
                            client_ip: current.client_ip
                        }
                    });
                });
            }
        }
    });

    /* =====================================================================
     * 8. 在线沙箱决策演算与配置发布/回滚中心（5+7 沙箱 + 7+5 变更集与快照）
     * ===================================================================== */
    var sandboxDraft = {
        method: "GET",
        host: "api.infra.local",
        path: "/api/orders/1001",
        client_ip: "127.0.0.1",
        headersText: "Authorization: Bearer demo-token\nX-Canary: beta",
        live_probe: false,
        lastResult: null
    };

    var SANDBOX_PRESETS = [
        { label: "常规业务放行", method: "GET", host: "api.infra.local", path: "/api/orders/1001", client_ip: "10.0.1.8", headersText: "Authorization: Bearer demo-token" },
        { label: "命中金丝雀", method: "GET", host: "api.infra.local", path: "/api/orders/1001", client_ip: "10.0.1.8", headersText: "Authorization: Bearer demo-token\nX-Canary: beta" },
        { label: "无 Token 401", method: "POST", host: "api.infra.local", path: "/api/orders/create", client_ip: "10.0.1.8", headersText: "" },
        { label: "WAF SQLi 403", method: "GET", host: "api.infra.local", path: "/api/orders?id=1 UNION SELECT * FROM users", client_ip: "203.0.113.9", headersText: "Authorization: Bearer demo-token" }
    ];

    function parseHeadersText(text) {
        var map = {};
        String(text || "").split(/\r?\n/).forEach(function (line) {
            var idx = line.indexOf(":");
            if (idx > 0) {
                var k = line.slice(0, idx).trim();
                var v = line.slice(idx + 1).trim();
                if (k) map[k] = v;
            }
        });
        return map;
    }

    Shell.registerView("debugger", {
        mount: function (container, params, seq) {
            var self = this;
            if (params && params.preset) {
                sandboxDraft.method = params.preset.method || sandboxDraft.method;
                sandboxDraft.host = params.preset.host || sandboxDraft.host;
                sandboxDraft.path = params.preset.path || sandboxDraft.path;
                if (params.preset.client_ip) sandboxDraft.client_ip = params.preset.client_ip;
            }
            return Promise.all([
                Api.request("/releases?limit=30", { abortKey: "dbg-rel" }),
                Api.request("/releases/pending", { abortKey: "dbg-pend" }).catch(function () { return []; })
            ]).then(function (res) {
                if (seq !== Shell.renderSeq) return;
                State.pendingChanges = Array.isArray(res[1]) ? res[1] : [];
                Shell.syncHeaderBadges();
                self.render(container, Array.isArray(res[0]) ? res[0] : []);
            });
        },
        render: function (container, releases) {
            var self = this;
            var res = sandboxDraft.lastResult;
            var latestRev = releases.length > 0 ? Number(releases[0].revision || 0) : 0;

            var headHtml = '<div class="gw-page-head">' +
                '<div><h1 class="gw-page-title">在线路由沙箱调试与配置发布中心</h1>' +
                '<p class="gw-page-sub">实时读取控制台最新配置演算请求链路，并支持声明式变更推送与历史快照一键回滚。</p></div></div>';

            var formCard = '<section class="gw-card gw-col-5 gw-stack-md">' +
                '<div class="gw-flex gw-wrap gw-gap-1">' + SANDBOX_PRESETS.map(function (p, i) {
                    return '<button type="button" class="gw-btn gw-btn-sm" data-sb-preset="' + i + '">' + U.esc(p.label) + "</button>";
                }).join("") + "</div>" +
                '<div class="gw-grid gw-grid-3">' +
                '<label class="gw-field"><span class="gw-faint" style="font-size:11px">Method</span><select id="gw-sb-method" class="gw-select mono">' +
                ["GET", "POST", "PUT", "DELETE", "PATCH"].map(function (m) { return '<option' + (sandboxDraft.method === m ? " selected" : "") + ">" + m + "</option>"; }).join("") + "</select></label>" +
                '<label class="gw-field" style="grid-column:span 2"><span class="gw-faint" style="font-size:11px">Host 域名</span><input id="gw-sb-host" class="gw-input mono" value="' + U.escAttr(sandboxDraft.host) + '"></label></div>' +
                '<div class="gw-grid gw-grid-3">' +
                '<label class="gw-field" style="grid-column:span 2"><span class="gw-faint" style="font-size:11px">请求路径 Path</span><input id="gw-sb-path" class="gw-input mono" value="' + U.escAttr(sandboxDraft.path) + '"></label>' +
                '<label class="gw-field"><span class="gw-faint" style="font-size:11px">来源 IP</span><input id="gw-sb-ip" class="gw-input mono" value="' + U.escAttr(sandboxDraft.client_ip) + '"></label></div>' +
                '<label class="gw-field"><span class="gw-faint" style="font-size:11px">Headers (每行 Key: Value)</span><textarea id="gw-sb-hdrs" class="gw-textarea mono" style="min-height:78px">' + U.esc(sandboxDraft.headersText) + "</textarea></label>" +
                '<label class="gw-flex gw-items-center gw-gap-1" style="font-size:12px;cursor:pointer;color:var(--gw-muted)"><input type="checkbox" id="gw-sb-live"' + (sandboxDraft.live_probe ? " checked" : "") + "> 同时向数据面发起真实代理探针</label>" +
                '<button type="button" class="gw-btn gw-btn-primary" id="gw-sb-run" style="width:100%;justify-content:center;padding:10px 16px">' + Icons.debugger + "执行网关决策沙箱演算</button></section>";

            var resultCardBody = !res
                ? '<div class="gw-stack-sm" style="height:100%;min-height:260px;align-items:center;justify-content:center;text-align:center;padding:24px">' +
                  '<div class="gw-plg-badge" style="width:48px;height:48px;background:var(--gw-primary-soft);color:var(--gw-primary);box-shadow:none">' + Icons.debugger + "</div>" +
                  '<strong style="font-size:14.5px;margin-top:4px">点击左侧按钮模拟真实请求穿越网关管道</strong>' +
                  '<p class="gw-muted" style="font-size:12.5px;max-width:420px;line-height:1.6">支持实时联动验证你在「上游节点」修改权重/探活、「插件市场」启停 WAF/JWT 或「灰度拓扑」调整规则后的真实拦截与分流结果。</p></div>'
                : '<div class="gw-stack-md">' +
                  '<div class="gw-flex gw-wrap gw-between gw-items-center gw-gap-2">' +
                  '<div class="gw-flex gw-wrap gw-items-center gw-gap-2">' + U.statusBadge(res.status) +
                  '<strong style="font-size:14px">' + U.esc(res.matched ? ("命中路由 " + (res.route_name || res.route_id)) : "未命中或已拦截") + "</strong>" +
                  (res.canary_hit ? '<span class="gw-pill gw-pill-violet">命中金丝雀灰度</span>' : "") +
                  (res.mirror_target ? '<span class="gw-pill gw-pill-amber">异步镜像 → ' + U.esc(res.mirror_target) + "</span>" : "") + "</div>" +
                  '<span class="mono gw-muted" style="font-size:12px">耗时 ' + U.esc(res.duration_ms) + " ms</span></div>" +
                  '<div class="gw-divider"></div>' +
                  '<div class="gw-grid gw-grid-2 mono" style="font-size:12px">' +
                  '<div class="gw-well" style="padding:10px 12px"><span class="gw-faint" style="display:block;font-size:11px">目标上游</span><strong class="gw-truncate" style="display:block;margin-top:3px">' + U.esc(res.target_uri || "-") + "</strong></div>" +
                  '<div class="gw-well" style="padding:10px 12px"><span class="gw-faint" style="display:block;font-size:11px">重写路径 / 消费者</span><strong class="gw-truncate" style="display:block;margin-top:3px">' + U.esc(res.rewritten_path || "-") + " · " + U.esc(res.consumer_name || "anonymous") + "</strong></div></div>" +
                  '<div class="gw-stack-sm">' + (res.steps || []).map(function (st, idx) {
                      return '<div class="gw-well gw-flex gw-between gw-items-center gw-gap-2" style="padding:10px 12px">' +
                          '<div class="gw-flex gw-items-center gw-gap-2 gw-min-w-0">' +
                          '<span class="gw-pill mono ' + (st.passed ? "gw-pill-emerald" : "gw-pill-rose") + '">' + (idx + 1) + ". " + (st.passed ? "PASS" : "BLOCK") + "</span>" +
                          '<strong style="font-size:12.5px">' + U.esc(st.stage) + "</strong></div>" +
                          '<span class="gw-muted gw-truncate" style="font-size:12px">' + U.esc(st.detail) + "</span></div>";
                  }).join("") + "</div>" +
                  (res.response_summary ? '<div class="gw-well mono gw-muted" style="font-size:12px">响应摘要：' + U.esc(res.response_summary) + "</div>" : "") + "</div>";

            var resultCard = '<section class="gw-card gw-col-7">' + resultCardBody + "</section>";

            var pendingHtml = State.pendingChanges.length === 0
                ? '<div class="gw-well gw-muted" style="text-align:center;padding:28px;font-size:12.5px">当前控制面与数据面配置已完全同步，无待推送变更。</div>'
                : '<div class="gw-stack-sm" style="max-height:360px;overflow-y:auto">' + State.pendingChanges.map(function (c) {
                    var typ = String(c.action_type || "UPDATE").toUpperCase();
                    var pCls = typ === "DELETE" ? "gw-pill-rose" : (typ === "CREATE" ? "gw-pill-emerald" : "gw-pill-amber");
                    return '<div class="gw-well gw-flex gw-between gw-items-center gw-gap-2" style="padding:10px 12px;font-size:12px">' +
                        '<div class="gw-flex gw-items-center gw-gap-2 gw-min-w-0">' +
                        '<span class="gw-pill mono ' + pCls + '">' + U.esc(typ) + "</span>" +
                        '<strong class="mono" style="flex-shrink:0">' + U.esc(c.resource || "-") + "</strong>" +
                        '<span class="gw-muted gw-truncate">' + U.esc(c.detail || "") + "</span></div>" +
                        '<span class="mono gw-faint" style="flex-shrink:0">' + U.esc(c.time_text || "") + "</span></div>";
                }).join("") + "</div>";

            var pendingCard = '<section class="gw-card gw-col-7 gw-stack-md">' +
                '<div class="gw-flex gw-between gw-items-center gw-gap-2">' +
                '<div><h2 class="gw-sec-title">待发布配置变更集 (' + State.pendingChanges.length + ")</h2>" +
                '<div class="gw-sec-sub">声明式变更记录，点击右侧按钮打包快照并原子热推送至数据面</div></div>' +
                '<button type="button" class="gw-btn gw-btn-primary gw-btn-sm" id="gw-dbg-publish">热推送至 rev #' + (latestRev + 1) + "</button></div>" +
                pendingHtml + "</section>";

            var releasesHtml = releases.length === 0
                ? '<div class="gw-well gw-muted" style="text-align:center;padding:28px;font-size:12.5px">暂无历史发布快照，点击左侧「热推送」归档当前全量配置。</div>'
                : '<div class="gw-stack-sm" style="max-height:360px;overflow-y:auto">' + releases.map(function (rel, idx) {
                    return '<div class="gw-well gw-stack-sm" style="padding:12px">' +
                        '<div class="gw-flex gw-between gw-items-center gw-gap-2">' +
                        '<div class="gw-flex gw-items-center gw-gap-2"><span class="mono" style="font-weight:750;color:var(--gw-primary)">rev #' + U.esc(rel.revision) + "</span>" +
                        (idx === 0 ? '<span class="gw-pill gw-pill-emerald" style="font-size:11px">生效中</span>' : "") + "</div>" +
                        (idx > 0
                            ? '<button type="button" class="gw-btn gw-btn-sm" data-rel-rb="' + U.escAttr(rel.revision) + '">一键回滚</button>'
                            : '<span class="mono gw-faint" style="font-size:11px">' + U.esc(U.fmtTime(rel.create_time)) + "</span>") + "</div>" +
                        '<div style="font-size:12.5px;color:var(--gw-ink-2)">' + U.esc(rel.summary || "全量配置快照发布") + "</div>" +
                        '<div class="mono gw-faint" style="font-size:11px">' + U.esc(rel.operator || "admin") + " · 包含 " + U.esc(rel.change_count || 0) + " 项变更</div></div>";
                }).join("") + "</div>";

            var releasesCard = '<section class="gw-card gw-col-5 gw-stack-md">' +
                '<div class="gw-flex gw-between gw-items-center"><div><h2 class="gw-sec-title">版本快照与回滚</h2>' +
                '<div class="gw-sec-sub">全量路由、上游、流量与安全策略原子快照</div></div>' +
                '<span class="gw-pill mono gw-pill-slate">rev #' + latestRev + "</span></div>" +
                releasesHtml + "</section>";

            container.innerHTML = headHtml +
                '<div class="gw-grid gw-grid-12">' + formCard + resultCard + "</div>" +
                '<div class="gw-grid gw-grid-12">' + pendingCard + releasesCard + "</div>";

            var runSimulation = function () {
                var runBtn = container.querySelector("#gw-sb-run");
                sandboxDraft.method = container.querySelector("#gw-sb-method").value;
                sandboxDraft.host = container.querySelector("#gw-sb-host").value.trim();
                sandboxDraft.path = container.querySelector("#gw-sb-path").value.trim() || "/";
                sandboxDraft.client_ip = container.querySelector("#gw-sb-ip").value.trim() || "127.0.0.1";
                sandboxDraft.headersText = container.querySelector("#gw-sb-hdrs").value;
                sandboxDraft.live_probe = container.querySelector("#gw-sb-live").checked;
                runBtn.disabled = true;
                runBtn.textContent = "演算中...";
                Api.request("/sandbox/simulate", {
                    method: "POST",
                    body: {
                        method: sandboxDraft.method,
                        host: sandboxDraft.host,
                        path: sandboxDraft.path,
                        client_ip: sandboxDraft.client_ip,
                        headers: parseHeadersText(sandboxDraft.headersText),
                        live_probe: sandboxDraft.live_probe
                    }
                }).then(function (data) {
                    sandboxDraft.lastResult = data;
                    self.render(container, releases);
                }).catch(function (err) {
                    runBtn.disabled = false;
                    runBtn.innerHTML = Icons.debugger + "执行网关决策沙箱演算";
                    Shell.toast("沙箱演算失败：" + err.message, "err");
                });
            };

            container.querySelector("#gw-dbg-publish").addEventListener("click", function () { Shell.openPublishModal(); });
            container.querySelector("#gw-sb-run").addEventListener("click", runSimulation);
            container.querySelectorAll("[data-sb-preset]").forEach(function (btn) {
                btn.addEventListener("click", function () {
                    var p = SANDBOX_PRESETS[Number(btn.getAttribute("data-sb-preset"))];
                    Object.assign(sandboxDraft, p);
                    self.render(container, releases);
                    runSimulation();
                });
            });

            container.querySelectorAll("[data-rel-rb]").forEach(function (btn) {
                btn.addEventListener("click", function () {
                    var rev = btn.getAttribute("data-rel-rb");
                    Shell.confirmDanger("回滚配置快照", "确认将网关全部路由、上游、流量策略与安全规则回滚至 rev #" + rev + " 并立即热推送数据面？", "确认回滚").then(function (yes) {
                        if (!yes) return;
                        Api.request("/releases/" + rev + "/rollback?operator=admin", { method: "POST" }).then(function (resObj) {
                            Shell.toast(resObj && resObj.message ? resObj.message : ("已回滚至 rev #" + rev), "ok");
                            Shell.refreshMeta();
                            Shell.navigate("debugger", null, true);
                        }).catch(function (err) { Shell.toast("回滚失败：" + err.message, "err"); });
                    });
                });
            });
        }
    });
})();
