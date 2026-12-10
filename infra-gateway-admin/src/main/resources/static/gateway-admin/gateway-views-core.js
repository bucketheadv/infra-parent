(function () {
    "use strict";

    var Api = window.GatewayApi;
    var U = window.GatewayUtils;
    var Icons = window.GatewayIcons;
    var Theme = window.GatewayTheme;
    var State = window.GatewayState;
    var Shell = window.GatewayShell;

    var PREDICATE_META = {
        Path: { label: "路径匹配 (Path)", fields: [{ key: "patterns", label: "路径表达式", placeholder: "/api/orders/**" }] },
        Method: { label: "请求方法 (Method)", fields: [{ key: "methods", label: "HTTP 方法（逗号分隔）", placeholder: "GET,POST" }] },
        Host: { label: "域名匹配 (Host)", fields: [{ key: "patterns", label: "域名模式", placeholder: "api.example.com" }] },
        Header: { label: "请求头匹配 (Header)", fields: [{ key: "header", label: "Header 名", placeholder: "X-Canary" }, { key: "regexp", label: "正则匹配", placeholder: "beta|v2" }] },
        Query: { label: "查询参数 (Query)", fields: [{ key: "param", label: "参数名", placeholder: "version" }, { key: "regexp", label: "正则（可选）", placeholder: "2.*" }] },
        Cookie: { label: "Cookie 匹配", fields: [{ key: "name", label: "Cookie 名", placeholder: "session_env" }, { key: "regexp", label: "正则", placeholder: "canary" }] },
        RemoteAddr: { label: "来源网段 (RemoteAddr)", fields: [{ key: "sources", label: "CIDR 列表", placeholder: "10.0.0.0/8" }] }
    };

    var FILTER_META = {
        StripPrefix: { label: "剥离路径前缀 (StripPrefix)", fields: [{ key: "parts", label: "剥离段数", placeholder: "1" }] },
        PrefixPath: { label: "补充路径前缀 (PrefixPath)", fields: [{ key: "prefix", label: "前缀路径", placeholder: "/v1" }] },
        RewritePath: { label: "正则重写路径 (RewritePath)", fields: [{ key: "regexp", label: "正则", placeholder: "/api/(?<segment>.*)" }, { key: "replacement", label: "替换为", placeholder: "/$\\{segment}" }] },
        SetPath: { label: "固定替换路径 (SetPath)", fields: [{ key: "template", label: "目标模板", placeholder: "/internal/{segment}" }] },
        AddRequestHeader: { label: "追加请求头 (AddRequestHeader)", fields: [{ key: "name", label: "Header 名", placeholder: "X-Gateway" }, { key: "value", label: "值", placeholder: "infra-gateway" }] },
        SetRequestHeader: { label: "覆写请求头 (SetRequestHeader)", fields: [{ key: "name", label: "Header 名", placeholder: "X-Env" }, { key: "value", label: "值", placeholder: "prod" }] },
        RemoveRequestHeader: { label: "移除请求头 (RemoveRequestHeader)", fields: [{ key: "name", label: "Header 名", placeholder: "X-Debug" }] },
        AddRequestParameter: { label: "追加查询参数 (AddRequestParameter)", fields: [{ key: "name", label: "参数名", placeholder: "source" }, { key: "value", label: "值", placeholder: "gateway" }] },
        RemoveRequestParameter: { label: "移除查询参数 (RemoveRequestParameter)", fields: [{ key: "name", label: "参数名", placeholder: "token" }] },
        AddResponseHeader: { label: "追加响应头 (AddResponseHeader)", fields: [{ key: "name", label: "Header 名", placeholder: "X-Frame-Options" }, { key: "value", label: "值", placeholder: "DENY" }] },
        SetResponseHeader: { label: "覆写响应头 (SetResponseHeader)", fields: [{ key: "name", label: "Header 名", placeholder: "Cache-Control" }, { key: "value", label: "值", placeholder: "no-store" }] },
        RemoveResponseHeader: { label: "移除响应头 (RemoveResponseHeader)", fields: [{ key: "name", label: "Header 名", placeholder: "Server" }] }
    };

    function extractRouteSummary(route) {
        var preds = Array.isArray(route.predicate_rules) ? route.predicate_rules : [];
        var filters = Array.isArray(route.filter_rules) ? route.filter_rules : [];
        var path = "/";
        var host = "*";
        var methods = ["ANY"];
        var rewrite = "";
        preds.forEach(function (rule) {
            var p = rule.params || {};
            if (rule.type === "Path" && (p.patterns || p.pattern)) {
                path = p.patterns || p.pattern;
            } else if (rule.type === "Host" && p.patterns) {
                host = p.patterns;
            } else if (rule.type === "Method" && p.methods) {
                methods = String(p.methods).split(",").map(function (m) { return m.trim().toUpperCase(); }).filter(Boolean);
            }
        });
        filters.forEach(function (f) {
            var p = f.params || {};
            if (f.type === "StripPrefix" && p.parts) {
                rewrite = "StripPrefix(" + p.parts + ")";
            } else if (f.type === "RewritePath" && p.replacement) {
                rewrite = p.replacement;
            } else if (f.type === "PrefixPath" && p.prefix) {
                rewrite = p.prefix + path;
            }
        });
        return { path: path, host: host, methods: methods.length ? methods : ["ANY"], rewrite: rewrite };
    }

    function buildCurlCommand(route) {
        var summary = extractRouteSummary(route);
        var method = summary.methods[0] === "ANY" ? "GET" : summary.methods[0];
        var samplePath = summary.path.replace(/\*\*/g, "demo").replace(/\*/g, "1");
        var base = (State.gatewayBaseUrl || "http://127.0.0.1:19080").replace(/\/$/, "");
        var cmd = "curl -i -X " + method + " '" + base + samplePath + "'";
        if (summary.host && summary.host !== "*") {
            cmd += " -H 'Host: " + summary.host + "'";
        }
        return cmd;
    }

    function buildRouteTrend(baseQps, enabled) {
        var b = Number(baseQps || 0);
        if (!enabled) return [0, 0, 0, 0, 0, 0, 0];
        if (b <= 0) return [8, 12, 10, 14, 13, 16, 15];
        return [0.82, 0.90, 0.86, 0.95, 0.98, 0.94, 1.0].map(function (k) { return Math.max(1, Math.round(b * k)); });
    }

    /* =====================================================================
     * 1. 监控总览视图（Porcelain 瓷白 & Apple Bento 轻玻璃 1:1 双原生设计）
     * ===================================================================== */
    function renderTrafficChart(canvas, tipEl, series, isBento) {
        if (!canvas) return function () {};
        var list = Array.isArray(series) && series.length >= 2 ? series : [
            { label: "-5m", qps: 0, p99_ms: 0, p50_ms: 0, error_rate: 0 },
            { label: "实时", qps: 0, p99_ms: 0, p50_ms: 0, error_rate: 0 }
        ];
        var hoverIdx = -1;

        function draw() {
            var rect = canvas.getBoundingClientRect();
            if (rect.width < 20 || rect.height < 20) return;
            var dpr = window.devicePixelRatio || 1;
            canvas.width = Math.round(rect.width * dpr);
            canvas.height = Math.round(rect.height * dpr);
            var ctx = canvas.getContext("2d");
            ctx.scale(dpr, dpr);

            var w = rect.width;
            var h = rect.height;
            var pad = { top: 14, right: 40, bottom: 24, left: 44 };
            var plotW = Math.max(10, w - pad.left - pad.right);
            var plotH = Math.max(10, h - pad.top - pad.bottom);

            var maxQps = Math.max(10, Math.max.apply(null, list.map(function (p) { return Number(p.qps || 0); })) * 1.15);
            var maxP99 = Math.max(20, Math.max.apply(null, list.map(function (p) { return Number(p.p99_ms || 0); })) * 1.25);

            ctx.clearRect(0, 0, w, h);
            ctx.font = "11px ui-monospace, SFMono-Regular, Menlo, monospace";

            var gridCount = isBento ? 3 : 4;
            for (var g = 0; g <= gridCount; g++) {
                var y = pad.top + (plotH * g) / gridCount;
                ctx.strokeStyle = isBento ? "rgba(15, 23, 42, 0.06)" : "#eef2f8";
                ctx.lineWidth = 1;
                ctx.beginPath();
                ctx.moveTo(pad.left, y);
                ctx.lineTo(w - pad.right, y);
                ctx.stroke();

                var qLabel = Math.round(maxQps * (1 - g / gridCount));
                ctx.fillStyle = "#94a3b8";
                ctx.textAlign = "right";
                ctx.fillText(U.fmtNum(qLabel), pad.left - 8, y + 4);

                var pLabel = Math.round(maxP99 * (1 - g / gridCount)) + "ms";
                ctx.textAlign = "left";
                ctx.fillText(pLabel, w - pad.right + 6, y + 4);
            }

            var xStep = list.length > 1 ? plotW / (list.length - 1) : plotW;
            var qpsPts = list.map(function (pt, idx) {
                return [pad.left + idx * xStep, pad.top + plotH - (Number(pt.qps || 0) / maxQps) * plotH];
            });
            var p99Pts = list.map(function (pt, idx) {
                return [pad.left + idx * xStep, pad.top + plotH - (Number(pt.p99_ms || 0) / maxP99) * plotH];
            });

            function traceSmooth(pts) {
                ctx.beginPath();
                ctx.moveTo(pts[0][0], pts[0][1]);
                for (var i = 1; i < pts.length; i++) {
                    var cx = (pts[i - 1][0] + pts[i][0]) / 2;
                    ctx.bezierCurveTo(cx, pts[i - 1][1], cx, pts[i][1], pts[i][0], pts[i][1]);
                }
            }

            var areaGrad = ctx.createLinearGradient(0, pad.top, 0, pad.top + plotH);
            if (isBento) {
                areaGrad.addColorStop(0, "rgba(37, 99, 235, 0.24)");
                areaGrad.addColorStop(1, "rgba(124, 58, 237, 0.01)");
            } else {
                areaGrad.addColorStop(0, "rgba(79, 70, 229, 0.22)");
                areaGrad.addColorStop(1, "rgba(79, 70, 229, 0.01)");
            }
            traceSmooth(qpsPts);
            ctx.lineTo(qpsPts[qpsPts.length - 1][0], pad.top + plotH);
            ctx.lineTo(qpsPts[0][0], pad.top + plotH);
            ctx.closePath();
            ctx.fillStyle = areaGrad;
            ctx.fill();

            traceSmooth(qpsPts);
            if (isBento) {
                var strokeG = ctx.createLinearGradient(pad.left, 0, w - pad.right, 0);
                strokeG.addColorStop(0, "#2563eb");
                strokeG.addColorStop(1, "#7c3aed");
                ctx.strokeStyle = strokeG;
                ctx.lineWidth = 2.6;
            } else {
                ctx.strokeStyle = "#4f46e5";
                ctx.lineWidth = 2.4;
            }
            ctx.stroke();

            traceSmooth(p99Pts);
            ctx.setLineDash([4, 4]);
            ctx.strokeStyle = isBento ? "#0d9488" : "#0ea5e9";
            ctx.lineWidth = 2;
            ctx.stroke();
            ctx.setLineDash([]);

            var tickEvery = Math.max(1, Math.floor(list.length / 6));
            ctx.fillStyle = "#94a3b8";
            ctx.textAlign = "center";
            for (var t = 0; t < list.length; t += tickEvery) {
                ctx.fillText(String(list[t].label || ""), qpsPts[t][0], h - 6);
            }

            if (hoverIdx >= 0 && hoverIdx < list.length) {
                var hx = qpsPts[hoverIdx][0];
                ctx.strokeStyle = isBento ? "rgba(37, 99, 235, 0.28)" : "rgba(79, 70, 229, 0.32)";
                ctx.lineWidth = 1;
                ctx.beginPath();
                ctx.moveTo(hx, pad.top);
                ctx.lineTo(hx, pad.top + plotH);
                ctx.stroke();

                [qpsPts[hoverIdx], p99Pts[hoverIdx]].forEach(function (pt, idx) {
                    ctx.beginPath();
                    ctx.arc(pt[0], pt[1], 4.8, 0, Math.PI * 2);
                    ctx.fillStyle = "#ffffff";
                    ctx.fill();
                    ctx.strokeStyle = idx === 0 ? (isBento ? "#2563eb" : "#4f46e5") : (isBento ? "#0d9488" : "#0ea5e9");
                    ctx.lineWidth = 2.4;
                    ctx.stroke();
                });
            }
        }

        function onMove(ev) {
            var rect = canvas.getBoundingClientRect();
            var padL = 44;
            var plotW = Math.max(10, rect.width - 84);
            var rx = ev.clientX - rect.left - padL;
            if (rx < 0 || rx > plotW) {
                hoverIdx = -1;
                if (tipEl) tipEl.classList.remove("visible");
                draw();
                return;
            }
            hoverIdx = Math.max(0, Math.min(list.length - 1, Math.round((rx / plotW) * (list.length - 1))));
            draw();
            if (tipEl && list[hoverIdx]) {
                var pt = list[hoverIdx];
                tipEl.innerHTML = '<div style="font-weight:700;color:var(--gw-ink)">' + U.esc(pt.label) + " 采样</div>" +
                    '<div class="mono" style="color:var(--gw-primary)">QPS: ' + U.esc(Number(pt.qps || 0).toLocaleString()) + " req/s</div>" +
                    '<div class="mono" style="color:' + (isBento ? "#7c3aed" : "#0284c7") + '">P99: ' + U.esc(pt.p99_ms) + "ms · P50: " + U.esc(pt.p50_ms) + "ms</div>" +
                    '<div class="mono" style="color:var(--gw-emerald)">5xx 错误率: ' + U.esc(Number(pt.error_rate || 0).toFixed(2)) + "%</div>";
                tipEl.style.left = Math.min(rect.width - 175, Math.max(10, ev.clientX - rect.left + 12)) + "px";
                tipEl.style.top = "10px";
                tipEl.classList.add("visible");
            }
        }

        function onLeave() {
            hoverIdx = -1;
            draw();
            if (tipEl) tipEl.classList.remove("visible");
        }

        draw();
        canvas.addEventListener("mousemove", onMove);
        canvas.addEventListener("mouseleave", onLeave);
        window.addEventListener("resize", draw);

        return function () {
            canvas.removeEventListener("mousemove", onMove);
            canvas.removeEventListener("mouseleave", onLeave);
            window.removeEventListener("resize", draw);
        };
    }

    function pickTopologyServices(services, policies) {
        var list = (services || []).slice(0, 3).map(function (s) {
            var pol = (policies || []).find(function (p) { return String(p.service_id) === String(s.id); });
            var sub = (s.protocol || "HTTP/1.1") + (pol && pol.canary_weight > 0 ? (" · 灰度 " + pol.canary_weight + "%") : (" · " + (s.lb_strategy || "WRR")));
            return { title: s.service_name || s.service_key, sub: sub };
        });
        while (list.length < 3) {
            var fallbacks = [
                { title: "核心业务集群", sub: "HTTP/2 · WRR" },
                { title: "支付与鉴权池", sub: "gRPC · mTLS" },
                { title: "AI / 边缘上游", sub: "HTTPS · 待接入" }
            ];
            list.push(fallbacks[list.length]);
        }
        return list;
    }

    function buildPorcelainTopologySvg(data, services, policies) {
        var svcs = pickTopologyServices(services, policies);
        var online = !!data.gateway_online;
        var pluginsCount = data.enabled_plugins || 0;
        var styles = [
            { stroke: "#c7d2fe", color: "#4f46e5", y: 12 },
            { stroke: "#a7f3d0", color: "#059669", y: 85 },
            { stroke: "#ddd6fe", color: "#7c3aed", y: 158 }
        ];
        return '<svg viewBox="0 0 460 218" style="width:100%;min-width:340px;height:auto;display:block" role="img" aria-label="网关实时流动粒子拓扑">' +
            '<defs><linearGradient id="gwEdgeGrad" x1="0" y1="0" x2="1" y2="1">' +
            '<stop offset="0%" stop-color="#4f46e5"/><stop offset="100%" stop-color="#0284c7"/>' +
            "</linearGradient></defs>" +
            '<path id="sf-p-in" d="M 88 109 L 175 109" fill="none" stroke="#c7d2fe" stroke-width="2.5"/>' +
            '<path id="sf-p-1" d="M 275 109 C 315 109, 315 36, 355 36" fill="none" stroke="#a5b4fc" stroke-width="2.2"/>' +
            '<path id="sf-p-2" d="M 275 109 L 355 109" fill="none" stroke="#6ee7b7" stroke-width="2.2"/>' +
            '<path id="sf-p-3" d="M 275 109 C 315 109, 315 182, 355 182" fill="none" stroke="#c4b5fd" stroke-width="2.2"/>' +
            (online
                ? '<circle r="3.6" fill="#4f46e5"><animateMotion dur="1.5s" repeatCount="indefinite" path="M 88 109 L 175 109"/></circle>' +
                  '<circle r="3.2" fill="#4f46e5"><animateMotion dur="2.1s" repeatCount="indefinite" path="M 275 109 C 315 109, 315 36, 355 36"/></circle>' +
                  '<circle r="3.2" fill="#059669"><animateMotion dur="1.8s" repeatCount="indefinite" path="M 275 109 L 355 109"/></circle>' +
                  '<circle r="3.2" fill="#7c3aed"><animateMotion dur="2.5s" repeatCount="indefinite" path="M 275 109 C 315 109, 315 182, 355 182"/></circle>'
                : "") +
            '<rect x="8" y="79" width="80" height="60" rx="12" fill="#ffffff" stroke="#e2e8f0" stroke-width="1.2"/>' +
            '<text x="48" y="104" text-anchor="middle" fill="#0f172a" font-size="12" font-weight="600">全球入口</text>' +
            '<text x="48" y="122" text-anchor="middle" fill="#64748b" font-size="11" class="mono">TLS 1.3</text>' +
            '<rect x="175" y="64" width="100" height="90" rx="14" fill="url(#gwEdgeGrad)"/>' +
            '<text x="225" y="96" text-anchor="middle" fill="#ffffff" font-size="13" font-weight="700">InfraGW</text>' +
            '<text x="225" y="114" text-anchor="middle" fill="#e0e7ff" font-size="11">WAF · JWT</text>' +
            '<text x="225" y="131" text-anchor="middle" fill="#e0e7ff" font-size="11" class="mono">' + U.esc(pluginsCount) + " 插件生效</text>" +
            svcs.map(function (item, idx) {
                var st = styles[idx];
                return '<g style="cursor:pointer" data-ov-go="upstreams">' +
                    '<rect x="355" y="' + st.y + '" width="98" height="48" rx="10" fill="#ffffff" stroke="' + st.stroke + '" stroke-width="1.2"/>' +
                    '<text x="404" y="' + (st.y + 21) + '" text-anchor="middle" fill="#0f172a" font-size="11.5" font-weight="600">' + U.esc(item.title.slice(0, 12)) + "</text>" +
                    '<text x="404" y="' + (st.y + 37) + '" text-anchor="middle" fill="' + st.color + '" font-size="10.5" class="mono">' + U.esc(item.sub.slice(0, 15)) + "</text></g>";
            }).join("") +
            "</svg>";
    }

    function buildBentoTopologySvg(data, services, policies) {
        var svcs = pickTopologyServices(services, policies);
        var online = !!data.gateway_online;
        var styles = [
            { stroke: "#bae6fd", color: "#0284c7", y: 10 },
            { stroke: "#a7f3d0", color: "#059669", y: 79 },
            { stroke: "#f5d0fe", color: "#9333ea", y: 148 }
        ];
        return '<svg viewBox="0 0 640 206" style="width:100%;min-width:440px;height:auto;display:block" role="img" aria-label="Bento 轻玻璃动态粒子流向拓扑">' +
            "<defs>" +
            '<linearGradient id="btGwCore" x1="0" y1="0" x2="1" y2="1"><stop offset="0%" stop-color="#2563eb"/><stop offset="100%" stop-color="#7c3aed"/></linearGradient>' +
            '<linearGradient id="btL1" x1="0" y1="0" x2="1" y2="0"><stop offset="0%" stop-color="#3b82f6"/><stop offset="100%" stop-color="#06b6d4"/></linearGradient>' +
            '<linearGradient id="btL2" x1="0" y1="0" x2="1" y2="0"><stop offset="0%" stop-color="#6366f1"/><stop offset="100%" stop-color="#10b981"/></linearGradient>' +
            '<linearGradient id="btL3" x1="0" y1="0" x2="1" y2="0"><stop offset="0%" stop-color="#8b5cf6"/><stop offset="100%" stop-color="#ec4899"/></linearGradient>' +
            "</defs>" +
            '<path d="M 118 103 L 228 103" fill="none" stroke="#93c5fd" stroke-width="3" stroke-linecap="round"/>' +
            '<path d="M 378 103 C 430 103, 435 34, 492 34" fill="none" stroke="url(#btL1)" stroke-width="2.8" stroke-opacity="0.72"/>' +
            '<path d="M 378 103 L 492 103" fill="none" stroke="url(#btL2)" stroke-width="2.8" stroke-opacity="0.72"/>' +
            '<path d="M 378 103 C 430 103, 435 172, 492 172" fill="none" stroke="url(#btL3)" stroke-width="2.8" stroke-opacity="0.72"/>' +
            (online
                ? '<circle r="4.5" fill="#2563eb"><animateMotion dur="1.4s" repeatCount="indefinite" path="M 118 103 L 228 103"/></circle>' +
                  '<circle r="4" fill="#06b6d4"><animateMotion dur="1.8s" repeatCount="indefinite" path="M 378 103 C 430 103, 435 34, 492 34"/></circle>' +
                  '<circle r="4" fill="#10b981"><animateMotion dur="1.6s" repeatCount="indefinite" path="M 378 103 L 492 103"/></circle>' +
                  '<circle r="4" fill="#ec4899"><animateMotion dur="2.1s" repeatCount="indefinite" path="M 378 103 C 430 103, 435 172, 492 172"/></circle>'
                : "") +
            '<rect x="10" y="69" width="108" height="68" rx="18" fill="rgba(255,255,255,0.92)" stroke="#e2e8f0" stroke-width="1.2"/>' +
            '<text x="64" y="98" text-anchor="middle" fill="#111827" font-size="13" font-weight="700">全球客户端</text>' +
            '<text x="64" y="118" text-anchor="middle" fill="#6b7280" font-size="11" class="mono">HTTPS / HTTP3</text>' +
            '<rect x="228" y="55" width="150" height="96" rx="22" fill="url(#btGwCore)"/>' +
            '<text x="303" y="90" text-anchor="middle" fill="#ffffff" font-size="14" font-weight="700">InfraGW Core</text>' +
            '<text x="303" y="110" text-anchor="middle" fill="#dbeafe" font-size="11">WAF · JWT · 限流 · 缓存</text>' +
            '<text x="303" y="130" text-anchor="middle" fill="#a7f3d0" font-size="11" class="mono">' + U.esc(data.enabled_plugins || 0) + " 插件 · rev #" + U.esc(data.current_revision || 0) + "</text>" +
            svcs.map(function (item, idx) {
                var st = styles[idx];
                return '<g style="cursor:pointer" data-ov-go="upstreams">' +
                    '<rect x="492" y="' + st.y + '" width="138" height="48" rx="16" fill="rgba(255,255,255,0.92)" stroke="' + st.stroke + '" stroke-width="1.2"/>' +
                    '<text x="561" y="' + (st.y + 21) + '" text-anchor="middle" fill="#111827" font-size="12" font-weight="700">' + U.esc(item.title.slice(0, 14)) + "</text>" +
                    '<text x="561" y="' + (st.y + 37) + '" text-anchor="middle" fill="' + st.color + '" font-size="11" class="mono">' + U.esc(item.sub.slice(0, 18)) + "</text></g>";
            }).join("") +
            "</svg>";
    }

    var overviewState = { range: "15m", livePulse: true };

    Shell.registerView("overview", {
        mount: function (container, params, seq) {
            var self = this;
            return Promise.all([
                Api.request("/overview?range=" + encodeURIComponent(overviewState.range), { abortKey: "overview" }),
                Api.request("/routes").catch(function () { return []; }),
                Api.request("/services").catch(function () { return []; }),
                Api.request("/traffic-policies").catch(function () { return []; })
            ]).then(function (res) {
                if (seq !== Shell.renderSeq) return;
                var data = res[0] || {};
                State.routes = Array.isArray(res[1]) ? res[1] : [];
                State.services = Array.isArray(res[2]) ? res[2] : [];
                State.trafficPolicies = Array.isArray(res[3]) ? res[3] : [];
                State.gatewayOnline = !!data.gateway_online;
                State.revision = data.current_revision || State.revision;
                Shell.syncHeaderBadges();
                self.render(container, data, seq);
            });
        },
        render: function (container, data, seq) {
            var self = this;
            var isBento = Theme.get() === "bento";
            var series = Array.isArray(data.series) ? data.series : [];
            var qpsHist = series.slice(-10).map(function (p) { return Number(p.qps || 0); });
            var latHist = series.slice(-10).map(function (p) { return Number(p.p99_ms || 0); });
            var errHist = series.slice(-10).map(function (p) { return Number(p.error_rate || 0) * 100; });

            var okTargets = Number(data.healthy_targets || 0);
            var totalTargets = Number(data.total_targets || 0);
            var okPct = totalTargets > 0 ? Math.round((okTargets / totalTargets) * 100) : 100;
            var s2 = Number(data.status2xx_count || 0);
            var s4 = Number(data.status4xx_count || 0);
            var s5 = Number(data.status5xx_count || 0);
            var sTot = Math.max(1, s2 + s4 + s5);
            var p2 = s2 + s4 + s5 === 0 ? 96 : Math.round((s2 / sTot) * 1000) / 10;
            var p4 = s2 + s4 + s5 === 0 ? 3 : Math.round((s4 / sTot) * 1000) / 10;
            var p5 = s2 + s4 + s5 === 0 ? 1 : Math.round((s5 / sTot) * 1000) / 10;
            var availPct = Math.max(0, 100 - Number(data.error_rate || 0)).toFixed(2);

            var nodes = Array.isArray(data.nodes) && data.nodes.length ? data.nodes : [{
                node_id: "edge-node-01",
                endpoint: data.gateway_base_url || State.gatewayBaseUrl,
                healthy: !!data.gateway_online,
                qps: data.total_qps || 0,
                active_routes: data.enabled_routes || 0
            }];

            var routeMetricMap = {};
            (Array.isArray(data.route_metrics) ? data.route_metrics : []).forEach(function (rm) {
                routeMetricMap[rm.route_id] = rm;
            });
            var hotRoutes = State.routes.filter(function (r) { return r.enabled; }).slice(0, 4);

            var offlineBanner = data.gateway_online ? "" :
                '<div class="gw-banner-warn"><div><strong>数据面当前未连通</strong> · 控制面自动展示持久化配置与静态视图，待 <span class="mono">' +
                U.esc(data.gateway_base_url || State.gatewayBaseUrl) + '</span> 启动后实时流量与粒子光轨即刻恢复。</div>' +
                '<button type="button" class="gw-btn gw-btn-sm" id="gw-ov-retry">重新探测</button></div>';

            if (isBento) {
                var activePol = State.trafficPolicies[0] || (State.services[0] ? {
                    service_id: State.services[0].id,
                    service_name: State.services[0].service_name,
                    stable_version: "v1",
                    canary_version: "v2-canary",
                    canary_weight: 0,
                    header_enabled: false,
                    header_key: "X-Canary",
                    header_value: "beta",
                    mirror_enabled: false,
                    mirror_ratio: 0
                } : null);
                var cw = activePol ? Number(activePol.canary_weight || 0) : 0;
                var sw = 100 - cw;
                var ringCirc = (2 * Math.PI * 48).toFixed(1);
                var ringOff = ((1 - okPct / 100) * 2 * Math.PI * 48).toFixed(1);

                var routeCols = ["#2563eb", "#0d9488", "#7c3aed", "#0284c7"];
                var bentoRoutesHtml = hotRoutes.length === 0
                    ? '<div class="gw-card gw-muted" style="text-align:center;padding:30px">暂无启用中的路由，前往「路由」创建首条转发管道。</div>'
                    : '<div class="gw-grid gw-grid-4">' + hotRoutes.map(function (r, idx) {
                        var sum = extractRouteSummary(r);
                        var m = routeMetricMap[r.route_id] || { qps: 0, p99_ms: 0, error_rate: 0 };
                        return '<div class="gw-card gw-card-hover gw-flex-col gw-between gw-gap-3" style="cursor:pointer" data-ov-dbg="' + U.escAttr(r.id) + '">' +
                            '<div class="gw-flex gw-between gw-items-start gw-gap-2">' +
                            '<div class="gw-min-w-0"><div class="gw-truncate" style="font-size:14px;font-weight:700">' + U.esc(r.route_name || r.route_id) + "</div>" +
                            '<div class="mono gw-truncate" style="font-size:12px;color:#2563eb;margin-top:2px">' + U.esc(sum.path) + "</div></div>" +
                            U.methodBadge(sum.methods[0]) + "</div>" +
                            '<div class="gw-flex gw-between gw-items-end gw-gap-2">' +
                            '<div><div class="mono" style="font-size:20px;font-weight:750">' + U.esc(U.fmtNum(m.qps || 0)) + '<span style="font-size:11px;font-weight:400;color:var(--gw-faint);margin-left:3px">qps</span></div>' +
                            '<div class="mono gw-muted" style="font-size:11.5px;margin-top:2px">P99 ' + U.esc(m.p99_ms || 0) + "ms · 错误 " + U.esc(Number(m.error_rate || 0).toFixed(2)) + "%</div></div>" +
                            U.sparklineSvg(buildRouteTrend(m.qps, r.enabled), routeCols[idx % 4], "bt-rt-" + r.id, 34, 92) + "</div></div>";
                    }).join("") + "</div>";

                container.innerHTML = offlineBanner +
                    '<div class="gw-grid gw-grid-12">' +
                    '<div class="gw-col-5 gw-bento-hero">' +
                    '<div class="gw-flex gw-between gw-items-center" style="position:relative;z-index:2">' +
                    '<span class="gw-bento-hero-chip"><span class="gw-live-dot' + (data.gateway_online ? "" : " offline") + '"></span>Edge Mesh · rev #' + U.esc(data.current_revision || 0) + "</span>" +
                    '<div class="gw-flex gw-items-center gw-gap-2" style="font-size:12px;opacity:.92"><span>实时</span>' +
                    '<button type="button" role="switch" aria-checked="' + (overviewState.livePulse ? "true" : "false") + '" class="gw-switch" id="gw-ov-pulse-sw" style="background:' + (overviewState.livePulse ? "#34d399" : "rgba(255,255,255,0.28)") + '"><span class="gw-switch-thumb"></span></button></div></div>' +
                    '<div class="gw-flex gw-between gw-items-end gw-gap-2" style="position:relative;z-index:2">' +
                    '<div><div style="font-size:11.5px;letter-spacing:.08em;text-transform:uppercase;opacity:.82;font-weight:600">全网实时入口吞吐</div>' +
                    '<div class="mono" style="font-size:44px;font-weight:800;letter-spacing:-0.03em;line-height:1;margin-top:8px">' + U.esc(Number(data.total_qps || 0).toLocaleString()) + "</div>" +
                    '<div style="font-size:12px;opacity:.88;margin-top:8px">req/s · ' + U.esc(data.enabled_routes || 0) + " 条活跃路由 · " + U.esc(data.enabled_plugins || 0) + " 项治理插件</div></div>" +
                    U.sparklineSvg(qpsHist, "#ffffff", "btHeroSp", 46, 114) + "</div>" +
                    '<div class="gw-grid gw-grid-3" style="position:relative;z-index:2">' +
                    '<div class="gw-bento-hero-stat"><div style="font-size:11px;opacity:.8">P99 延迟</div><div class="mono" style="font-size:18px;font-weight:750;margin-top:2px">' + U.esc(data.p99_ms || 0) + "ms</div></div>" +
                    '<div class="gw-bento-hero-stat"><div style="font-size:11px;opacity:.8">5xx 异常率</div><div class="mono" style="font-size:18px;font-weight:750;margin-top:2px">' + U.esc(Number(data.error_rate || 0).toFixed(2)) + "%</div></div>" +
                    '<div class="gw-bento-hero-stat"><div style="font-size:11px;opacity:.8">WAF 拦截</div><div class="mono" style="font-size:18px;font-weight:750;margin-top:2px">' + U.esc(U.fmtNum((data.waf_blocked_count || 0) + (data.rate_limited_count || 0))) + "</div></div>" +
                    "</div></div>" +
                    '<div class="gw-col-7 gw-card gw-flex-col gw-between gw-gap-3">' +
                    '<div class="gw-flex gw-wrap gw-between gw-items-center gw-gap-2">' +
                    '<div><div class="gw-sec-title" style="font-size:16px">边缘流量动态光轨拓扑</div><div class="gw-sec-sub">实时可视光点映射入口 TLS 1.3 → 策略引擎 → 多协议上游集群</div></div>' +
                    '<div class="gw-flex gw-gap-1"><button type="button" class="gw-btn gw-btn-sm" data-ov-go="debugger">在线沙箱</button>' +
                    '<button type="button" class="gw-btn gw-btn-sm" style="color:var(--gw-primary)" data-ov-go="traffic">灰度编排 →</button></div></div>' +
                    '<div class="gw-well" style="padding:10px;overflow-x:auto">' + buildBentoTopologySvg(data, State.services, State.trafficPolicies) + "</div></div>" +
                    '<div class="gw-col-6 gw-card gw-flex-col gw-between">' +
                    '<div class="gw-flex gw-wrap gw-between gw-items-center gw-gap-2" style="margin-bottom:10px">' +
                    '<div><div class="gw-sec-title">吞吐与 P99 延迟波形</div><div class="gw-sec-sub">平滑贝塞尔面积渐变 · 悬停查看精确采样</div></div>' +
                    '<div class="gw-segmented">' + ["15m", "1h", "6h", "24h"].map(function (r) {
                        return '<button type="button" class="gw-seg-btn' + (overviewState.range === r ? " active" : "") + '" data-ov-range="' + r + '">' + r + "</button>";
                    }).join("") + "</div></div>" +
                    '<div class="gw-chart-box" style="height:212px"><canvas id="gw-ov-canvas" class="gw-chart-canvas"></canvas><div id="gw-ov-tip" class="gw-chart-tip"></div></div></div>' +
                    '<div class="gw-col-3 gw-card gw-flex-col gw-between gw-gap-3">' +
                    '<div class="gw-flex gw-between gw-items-center gw-gap-2"><div class="gw-sec-title">上游健康度</div>' +
                    '<span class="gw-pill mono ' + (okPct === 100 ? "gw-pill-emerald" : "gw-pill-amber") + '">' + okTargets + "/" + totalTargets + " 在线</span></div>" +
                    '<div class="gw-ring-wrap"><svg viewBox="0 0 120 120" width="132" height="132" style="transform:rotate(-90deg)">' +
                    '<defs><linearGradient id="btRingG" x1="0" y1="0" x2="1" y2="1"><stop offset="0%" stop-color="#10b981"/><stop offset="100%" stop-color="#2563eb"/></linearGradient></defs>' +
                    '<circle cx="60" cy="60" r="48" fill="none" stroke="rgba(15,23,42,0.07)" stroke-width="11"/>' +
                    '<circle cx="60" cy="60" r="48" fill="none" stroke="url(#btRingG)" stroke-width="11" stroke-linecap="round" stroke-dasharray="' + ringCirc + '" stroke-dashoffset="' + ringOff + '"/></svg>' +
                    '<div class="gw-ring-center"><div class="mono" style="font-size:24px;font-weight:800">' + okPct + '%</div><div class="gw-muted" style="font-size:11px">实例健康</div></div></div>' +
                    '<div class="gw-grid gw-grid-2" style="gap:8px">' + nodes.slice(0, 4).map(function (n) {
                        return '<div class="gw-well gw-flex gw-items-center gw-gap-1" style="padding:7px 10px">' +
                            '<span class="gw-live-dot' + (n.healthy ? "" : " offline") + '"></span>' +
                            '<span class="mono gw-truncate" style="font-size:11px;font-weight:600">' + U.esc(n.node_id) + "</span></div>";
                    }).join("") + "</div></div>" +
                    '<div class="gw-col-3 gw-card gw-flex-col gw-between gw-gap-3">' +
                    '<div class="gw-flex gw-between gw-items-center gw-gap-2"><div class="gw-sec-title">快捷金丝雀</div>' +
                    '<span class="gw-pill mono gw-pill-amber" id="gw-bento-canary-val">' + cw + "% 灰度</span></div>" +
                    (activePol
                        ? '<div class="gw-stack-sm">' +
                          '<div class="gw-muted mono gw-truncate" style="font-size:12px">' + U.esc(activePol.service_name || activePol.service_key) + "</div>" +
                          '<div class="gw-split-bar"><div class="gw-split-stable" id="gw-bento-sp-st" style="width:' + sw + '%"></div><div class="gw-split-canary" id="gw-bento-sp-ca" style="width:' + cw + '%"></div></div>' +
                          '<div class="gw-flex gw-between mono gw-muted" style="font-size:11.5px"><span id="gw-bento-st-txt">' + U.esc(activePol.stable_version || "v1") + " (" + sw + '%)</span><span id="gw-bento-ca-txt">' + U.esc(activePol.canary_version || "v2") + " (" + cw + "%)</span></div>" +
                          '<input type="range" min="0" max="100" step="5" value="' + cw + '" class="gw-range" id="gw-bento-canary-range"></div>' +
                          '<div class="gw-well gw-stack-sm" style="padding:10px 12px;font-size:12px">' +
                          '<div class="gw-flex gw-between"><span class="gw-muted">Header 染色</span><span class="mono" style="font-weight:650">' + (activePol.header_enabled ? U.esc(activePol.header_key + ": " + activePol.header_value) : "未开启") + "</span></div>" +
                          '<div class="gw-flex gw-between"><span class="gw-muted">影子镜像</span><span class="mono" style="font-weight:650;color:var(--gw-violet)">' + (activePol.mirror_enabled ? (U.esc(activePol.mirror_ratio) + "% 开启") : "已关闭") + "</span></div></div>"
                        : '<div class="gw-muted" style="font-size:12px">先在「上游节点」创建服务池，即可在此直接微调灰度比例。</div><button type="button" class="gw-btn gw-btn-sm" data-ov-go="traffic">去灰度拓扑</button>') +
                    "</div></div>" +
                    '<div class="gw-stack-sm">' +
                    '<div class="gw-flex gw-between gw-items-center" style="padding:0 4px"><div class="gw-sec-title">核心路由实时卡片</div>' +
                    '<button type="button" class="gw-link-btn" data-ov-go="routes">进入路由编排 (' + State.routes.length + ") →</button></div>" +
                    bentoRoutesHtml + "</div>";
            } else {
                var smallCirc = (2 * Math.PI * 19).toFixed(1);
                var smallOff = ((1 - okPct / 100) * 2 * Math.PI * 19).toFixed(1);
                var hotGrid = hotRoutes.length === 0
                    ? '<div class="gw-card gw-muted" style="text-align:center;padding:30px">暂无启用中的路由规则，可前往「路由管理」创建并绑定上游服务。</div>'
                    : '<div class="gw-grid gw-grid-2">' + hotRoutes.map(function (r) {
                        var sum = extractRouteSummary(r);
                        var m = routeMetricMap[r.route_id] || { qps: 0, p99_ms: 0, error_rate: 0 };
                        return '<div class="gw-card gw-card-hover gw-stack-sm" style="padding:16px">' +
                            '<div class="gw-flex gw-between gw-items-start gw-gap-2">' +
                            '<div class="gw-min-w-0"><div class="gw-truncate" style="font-size:14px;font-weight:650">' + U.esc(r.route_name || r.route_id) + "</div>" +
                            '<div class="mono gw-truncate" style="font-size:12px;color:var(--gw-primary);margin-top:2px">' + U.esc((sum.host === "*" ? "" : sum.host) + sum.path) + "</div></div>" +
                            '<button type="button" class="gw-btn gw-btn-sm" data-ov-dbg="' + U.escAttr(r.id) + '">调试</button></div>' +
                            '<div class="gw-divider"></div>' +
                            '<div class="gw-flex gw-between gw-items-center gap-2">' +
                            '<div class="gw-flex gw-gap-3" style="font-size:12px">' +
                            '<div><span class="gw-faint" style="display:block;font-size:11px">QPS</span><strong class="mono">' + U.esc(Number(m.qps || 0).toLocaleString()) + "</strong></div>" +
                            '<div><span class="gw-faint" style="display:block;font-size:11px">P99</span><strong class="mono">' + U.esc(m.p99_ms || 0) + "ms</strong></div>" +
                            '<div><span class="gw-faint" style="display:block;font-size:11px">错误率</span><strong class="mono" style="color:var(--gw-emerald)">' + U.esc(Number(m.error_rate || 0).toFixed(2)) + "%</strong></div></div>" +
                            U.sparklineSvg(buildRouteTrend(m.qps, r.enabled), "#4f46e5", "sf-rt-" + r.id, 30, 96) + "</div></div>";
                    }).join("") + "</div>";

                container.innerHTML = '<div class="gw-page-head">' +
                    '<div><div class="gw-kicker"><span class="gw-live-dot' + (data.gateway_online ? "" : " offline") + '"></span>Global Edge Mesh Active</div>' +
                    '<h1 class="gw-page-title">实时边缘流量与网关健康总览</h1></div>' +
                    '<div class="gw-flex gw-wrap gw-items-center gw-gap-2">' +
                    '<div class="gw-segmented">' + ["15m", "1h", "6h", "24h"].map(function (r) {
                        return '<button type="button" class="gw-seg-btn' + (overviewState.range === r ? " active" : "") + '" data-ov-range="' + r + '">' + r + "</button>";
                    }).join("") + "</div>" +
                    '<div class="gw-live-chip"><span>实时脉搏</span>' +
                    '<button type="button" role="switch" aria-checked="' + (overviewState.livePulse ? "true" : "false") + '" class="gw-switch" id="gw-ov-pulse-sw"><span class="gw-switch-thumb"></span></button></div></div></div>' +
                    offlineBanner +
                    '<div class="gw-grid gw-grid-4">' +
                    '<div class="gw-card gw-card-hover gw-flex-col gw-between gw-gap-3">' +
                    '<div class="gw-flex gw-between gw-items-center"><span class="gw-muted" style="font-size:12px;font-weight:500">边缘入口吞吐 (QPS)</span><span class="gw-pill gw-pill-emerald">' + (data.gateway_online ? "实时在线" : "离线降级") + "</span></div>" +
                    '<div class="gw-flex gw-between gw-items-end gw-gap-2"><div><div class="gw-kpi-value mono">' + U.esc(Number(data.total_qps || 0).toLocaleString()) + '</div><div class="gw-faint" style="font-size:12px;margin-top:6px">req / sec · ' + U.esc(data.enabled_routes || 0) + " 条活跃路由</div></div>" +
                    U.sparklineSvg(qpsHist, "#4f46e5", "sfSpQps") + "</div></div>" +
                    '<div class="gw-card gw-card-hover gw-flex-col gw-between gw-gap-3">' +
                    '<div class="gw-flex gw-between gw-items-center"><span class="gw-muted" style="font-size:12px;font-weight:500">P99 / P50 端到端延迟</span><span class="gw-pill gw-pill-indigo">P50 ' + U.esc(data.p50_ms || 0) + "ms</span></div>" +
                    '<div class="gw-flex gw-between gw-items-end gw-gap-2"><div><div class="gw-kpi-value mono">' + U.esc(data.p99_ms || 0) + '<span style="font-size:14px;font-weight:500;color:var(--gw-faint);margin-left:2px">ms</span></div><div class="gw-faint" style="font-size:12px;margin-top:6px">全链路响应 SLA 观测</div></div>' +
                    U.sparklineSvg(latHist, "#0284c7", "sfSpLat") + "</div></div>" +
                    '<div class="gw-card gw-card-hover gw-flex-col gw-between gw-gap-3">' +
                    '<div class="gw-flex gw-between gw-items-center"><span class="gw-muted" style="font-size:12px;font-weight:500">5xx 异常率 / 安全拦截</span><span class="gw-pill gw-pill-emerald">' + U.esc(availPct) + "% 可用</span></div>" +
                    '<div class="gw-flex gw-between gw-items-end gw-gap-2"><div><div class="gw-kpi-value mono">' + U.esc(Number(data.error_rate || 0).toFixed(2)) + '<span style="font-size:14px;font-weight:500;color:var(--gw-faint);margin-left:2px">%</span></div><div class="gw-faint" style="font-size:12px;margin-top:6px">WAF ' + U.esc(data.waf_blocked_count || 0) + " · 限流 " + U.esc(data.rate_limited_count || 0) + "</div></div>" +
                    U.sparklineSvg(errHist, "#059669", "sfSpErr") + "</div></div>" +
                    '<div class="gw-card gw-card-hover gw-flex-col gw-between gw-gap-3">' +
                    '<div class="gw-flex gw-between gw-items-center"><span class="gw-muted" style="font-size:12px;font-weight:500">上游实例健康度</span><span class="gw-pill ' + (okPct === 100 ? "gw-pill-emerald" : "gw-pill-amber") + '">' + okTargets + "/" + totalTargets + " Healthy</span></div>" +
                    '<div class="gw-flex gw-between gw-items-center gw-gap-2"><div><div class="gw-kpi-value mono">' + okPct + '<span style="font-size:14px;font-weight:500;color:var(--gw-faint);margin-left:2px">%</span></div><div class="gw-faint" style="font-size:12px;margin-top:6px">' + U.esc(data.enabled_routes || 0) + " 活跃路由 · " + U.esc(data.enabled_plugins || 0) + " 生效插件</div></div>" +
                    '<svg viewBox="0 0 48 48" width="48" height="48" style="transform:rotate(-90deg);flex-shrink:0"><circle cx="24" cy="24" r="19" fill="none" stroke="#eef2f8" stroke-width="5"/><circle cx="24" cy="24" r="19" fill="none" stroke="' + (okPct === 100 ? "#059669" : "#d97706") + '" stroke-width="5" stroke-linecap="round" stroke-dasharray="' + smallCirc + '" stroke-dashoffset="' + smallOff + '"/></svg></div></div>' +
                    "</div>" +
                    '<div class="gw-grid gw-grid-12">' +
                    '<div class="gw-col-7 gw-card gw-flex-col gw-between">' +
                    '<div class="gw-flex gw-wrap gw-between gw-items-center gw-gap-2" style="margin-bottom:12px">' +
                    '<div><div class="gw-sec-title">全网吞吐与 P99 延迟趋势</div><div class="gw-sec-sub">悬停曲线可查看精确采样点 QPS、P99 与错误率</div></div>' +
                    '<div class="gw-flex gw-gap-3" style="font-size:12px;color:var(--gw-muted)">' +
                    '<span class="gw-flex gw-items-center gw-gap-1"><span style="width:9px;height:9px;border-radius:9999px;background:#4f46e5;display:inline-block"></span>入口 QPS</span>' +
                    '<span class="gw-flex gw-items-center gw-gap-1"><span style="width:9px;height:9px;border-radius:9999px;background:#0ea5e9;display:inline-block"></span>P99 延迟 (ms)</span></div></div>' +
                    '<div class="gw-chart-box" style="height:248px"><canvas id="gw-ov-canvas" class="gw-chart-canvas"></canvas><div id="gw-ov-tip" class="gw-chart-tip"></div></div></div>' +
                    '<div class="gw-col-5 gw-card gw-flex-col gw-between gw-gap-3">' +
                    '<div class="gw-flex gw-between gw-items-center"><div><div class="gw-sec-title">实时请求流水线拓扑</div><div class="gw-sec-sub">客户端 → WAF/鉴权/限流 → 多协议上游集群</div></div>' +
                    '<button type="button" class="gw-btn gw-btn-sm" data-ov-go="traffic">流量编排</button></div>' +
                    '<div class="gw-well" style="padding:10px;overflow-x:auto">' + buildPorcelainTopologySvg(data, State.services, State.trafficPolicies) + "</div>" +
                    '<div class="gw-stack-sm" style="gap:6px"><div class="gw-flex gw-between" style="font-size:12px"><span class="gw-muted">响应状态占比</span><span class="mono gw-ink-2">2xx ' + p2 + "% · 4xx " + p4 + "% · 5xx " + p5 + "%</span></div>" +
                    '<div class="gw-status-bar"><span class="gw-sb-2xx" style="width:' + Math.max(4, p2) + '%"></span><span class="gw-sb-4xx" style="width:' + Math.max(2, p4) + '%"></span><span class="gw-sb-5xx" style="width:' + Math.max(1, p5) + '%"></span></div></div></div></div>' +
                    '<div class="gw-grid gw-grid-12">' +
                    '<div class="gw-col-8 gw-stack-sm"><div class="gw-flex gw-between gw-items-center" style="padding:0 4px"><div class="gw-sec-title">热点路由实时脉搏</div>' +
                    '<button type="button" class="gw-link-btn" data-ov-go="routes">管理全部 ' + State.routes.length + " 条路由 →</button></div>" + hotGrid + "</div>" +
                    '<div class="gw-col-4 gw-stack-sm"><div class="gw-flex gw-between gw-items-center" style="padding:0 4px"><div class="gw-sec-title">数据面边缘集群节点</div>' +
                    '<span class="mono gw-faint" style="font-size:12px">rev #' + U.esc(data.current_revision || 0) + "</span></div>" +
                    '<div class="gw-card gw-stack-sm" style="padding:14px">' + nodes.map(function (n) {
                        return '<div class="gw-well gw-flex gw-between gw-items-center gw-gap-2">' +
                            '<div class="gw-min-w-0"><div class="gw-flex gw-items-center gw-gap-2"><span class="gw-live-dot' + (n.healthy ? "" : " offline") + '"></span>' +
                            '<strong class="mono" style="font-size:12.5px">' + U.esc(n.node_id) + "</strong></div>" +
                            '<div class="mono gw-faint gw-truncate" style="font-size:11.5px;margin-top:2px">' + U.esc(n.endpoint) + "</div></div>" +
                            '<div class="mono" style="text-align:right;font-size:12px;flex-shrink:0"><strong>' + U.esc(Number(n.qps || 0).toLocaleString()) + ' rps</strong><div class="gw-muted" style="font-size:11px">' + U.esc(n.active_routes || 0) + " 活跃路由</div></div></div>";
                    }).join("") + "</div></div></div>";
            }

            var cleanupChart = renderTrafficChart(
                container.querySelector("#gw-ov-canvas"),
                container.querySelector("#gw-ov-tip"),
                series,
                isBento
            );
            Shell.onCleanup(cleanupChart);

            container.querySelectorAll("[data-ov-range]").forEach(function (btn) {
                btn.addEventListener("click", function () {
                    overviewState.range = btn.getAttribute("data-ov-range");
                    Shell.navigate("overview", null, true);
                });
            });
            container.querySelectorAll("[data-ov-go]").forEach(function (el) {
                el.addEventListener("click", function () {
                    Shell.navigate(el.getAttribute("data-ov-go"));
                });
            });
            container.querySelectorAll("[data-ov-dbg]").forEach(function (el) {
                el.addEventListener("click", function () {
                    var rid = el.getAttribute("data-ov-dbg");
                    var r = State.routes.find(function (x) { return String(x.id) === String(rid); });
                    if (!r) return;
                    var sum = extractRouteSummary(r);
                    Shell.navigate("debugger", {
                        preset: {
                            method: sum.methods[0] === "ANY" ? "GET" : sum.methods[0],
                            host: sum.host === "*" ? "api.infra.local" : sum.host,
                            path: sum.path.replace(/\*\*/g, "sample").replace(/\*/g, "1")
                        }
                    });
                });
            });
            var retryBtn = container.querySelector("#gw-ov-retry");
            if (retryBtn) retryBtn.addEventListener("click", function () { Shell.navigate("overview", null, true); });
            var pulseSw = container.querySelector("#gw-ov-pulse-sw");
            if (pulseSw) {
                pulseSw.addEventListener("click", function () {
                    overviewState.livePulse = !overviewState.livePulse;
                    Shell.navigate("overview", null, true);
                });
            }

            var rangeEl = container.querySelector("#gw-bento-canary-range");
            if (isBento && rangeEl && State.services.length > 0) {
                var targetPol = State.trafficPolicies[0] || {
                    service_id: State.services[0].id,
                    stable_version: "v1",
                    canary_version: "v2-canary",
                    canary_weight: 0,
                    header_enabled: false,
                    header_key: "X-Canary",
                    header_value: "beta",
                    mirror_enabled: false,
                    mirror_ratio: 0,
                    mirror_target: "",
                    cb_enabled: true,
                    cb_error_pct: 5,
                    cb_min_requests: 100,
                    cb_break_sec: 30
                };
                rangeEl.addEventListener("input", function () {
                    var w = Number(rangeEl.value);
                    var s = 100 - w;
                    var vEl = container.querySelector("#gw-bento-canary-val");
                    var spS = container.querySelector("#gw-bento-sp-st");
                    var spC = container.querySelector("#gw-bento-sp-ca");
                    var txS = container.querySelector("#gw-bento-st-txt");
                    var txC = container.querySelector("#gw-bento-ca-txt");
                    if (vEl) vEl.textContent = w + "% 灰度";
                    if (spS) spS.style.width = s + "%";
                    if (spC) spC.style.width = w + "%";
                    if (txS) txS.textContent = (targetPol.stable_version || "v1") + " (" + s + "%)";
                    if (txC) txC.textContent = (targetPol.canary_version || "v2") + " (" + w + "%)";
                });
                rangeEl.addEventListener("change", function () {
                    var payload = Object.assign({}, targetPol, { canary_weight: Number(rangeEl.value) });
                    Api.request("/traffic-policies", { method: "POST", body: payload }).then(function (saved) {
                        if (saved) State.trafficPolicies[0] = saved;
                        Shell.toast("已将金丝雀灰度比例调整为 " + payload.canary_weight + "%", "ok");
                        Shell.refreshMeta();
                    }).catch(function (err) { Shell.toast("保存失败：" + err.message, "err"); });
                });
            }

            if (overviewState.livePulse) {
                Shell.every(function () {
                    if (State.view !== "overview" || seq !== Shell.renderSeq) return;
                    Api.request("/overview?range=" + encodeURIComponent(overviewState.range), { abortKey: "overview-poll" })
                        .then(function (fresh) {
                            if (seq !== Shell.renderSeq || !fresh) return;
                            State.gatewayOnline = !!fresh.gateway_online;
                            Shell.syncHeaderBadges();
                            self.render(container, fresh, seq);
                        }).catch(function () {});
                }, 10000);
            }
        }
    });

    /* =====================================================================
     * 2. 路由管理视图（12列三等分可视化管道卡 + 右侧规则抽屉编辑器）
     * ===================================================================== */
    var routeFilter = { keyword: "", method: "ALL", status: "ALL" };

    function renderRuleRowHtml(kind, rule, idx) {
        var metaMap = kind === "predicate" ? PREDICATE_META : FILTER_META;
        var type = metaMap[rule.type] ? rule.type : Object.keys(metaMap)[0];
        var meta = metaMap[type];
        var params = rule.params || {};
        var typeOptions = Object.keys(metaMap).map(function (k) {
            return '<option value="' + U.escAttr(k) + '"' + (k === type ? " selected" : "") + ">" + U.esc(metaMap[k].label) + "</option>";
        }).join("");
        var inputs = meta.fields.map(function (f) {
            var val = params[f.key] !== undefined ? params[f.key] : "";
            return '<label class="gw-field" style="flex:1"><span class="gw-faint" style="font-size:11px">' + U.esc(f.label) + "</span>" +
                '<input class="gw-input mono" data-rule-param="' + U.escAttr(f.key) + '" value="' + U.escAttr(val) + '" placeholder="' + U.escAttr(f.placeholder) + '"></label>';
        }).join("");

        return '<div class="gw-well gw-stack-sm" data-rule-row="' + kind + '" data-rule-idx="' + idx + '">' +
            '<div class="gw-flex gw-between gw-items-center gw-gap-2">' +
            '<select class="gw-select" data-rule-type style="flex:1">' + typeOptions + "</select>" +
            '<button type="button" class="gw-btn gw-btn-sm gw-btn-danger" data-rule-del>' + Icons.trash + "</button></div>" +
            '<div class="gw-flex gw-wrap gw-gap-2">' + inputs + "</div></div>";
    }

    function openRouteDrawer(route, services, plugins, onSaved) {
        var isEdit = !!(route && route.id);
        var model = route ? JSON.parse(JSON.stringify(route)) : {
            route_id: "",
            route_name: "",
            service_id: services[0] ? services[0].id : null,
            predicate_rules: [{ type: "Path", params: { patterns: "/api/**" } }],
            filter_rules: [{ type: "StripPrefix", params: { parts: "1" } }],
            plugin_codes: [],
            timeout_ms: 3000,
            retries: 0,
            order: 0,
            enabled: true
        };

        var serviceOpts = services.map(function (s) {
            var sel = Number(model.service_id) === Number(s.id) ? " selected" : "";
            return '<option value="' + U.escAttr(s.id) + '"' + sel + ">" + U.esc(s.service_name) + " (" + U.esc(s.uri) + ")</option>";
        }).join("");

        var pluginChips = plugins.map(function (p) {
            var checked = (model.plugin_codes || []).indexOf(p.plugin_code) !== -1;
            return '<label class="gw-pill ' + (checked ? "gw-pill-indigo" : "gw-pill-slate") + '" style="cursor:pointer">' +
                '<input type="checkbox" data-rt-plugin="' + U.escAttr(p.plugin_code) + '"' + (checked ? " checked" : "") + ' style="margin-right:4px">' +
                U.esc(p.plugin_name) + "</label>";
        }).join("");

        var bodyHtml = '<div class="gw-grid gw-grid-2">' +
            '<label class="gw-field"><span class="gw-label">路由 ID *</span><input id="gw-rt-id" class="gw-input mono" value="' + U.escAttr(model.route_id) + '" placeholder="order-api"></label>' +
            '<label class="gw-field"><span class="gw-label">路由名称</span><input id="gw-rt-name" class="gw-input" value="' + U.escAttr(model.route_name) + '" placeholder="订单核心接口"></label></div>' +
            '<label class="gw-field"><span class="gw-label">所属上游服务 *</span>' +
            (services.length ? '<select id="gw-rt-service" class="gw-select">' + serviceOpts + "</select>"
                : '<div class="gw-well gw-muted">尚未配置后端服务，请先在「上游与节点」中新建服务。</div>') + "</label>" +
            '<div class="gw-grid gw-grid-3">' +
            '<label class="gw-field"><span class="gw-label">超时（ms）</span><input id="gw-rt-timeout" type="number" min="100" max="300000" class="gw-input mono" value="' + U.escAttr(model.timeout_ms || 3000) + '"></label>' +
            '<label class="gw-field"><span class="gw-label">失败重试</span><input id="gw-rt-retries" type="number" min="0" max="10" class="gw-input mono" value="' + U.escAttr(model.retries || 0) + '"></label>' +
            '<label class="gw-field"><span class="gw-label">优先级 Order</span><input id="gw-rt-order" type="number" class="gw-input mono" value="' + U.escAttr(model.order || 0) + '"></label></div>' +
            '<div class="gw-flex gw-between gw-items-center gw-well"><div><div style="font-size:13px;font-weight:600">启用路由</div><div class="gw-muted" style="font-size:12px">停用后不参与数据面流量转发</div></div>' +
            '<button type="button" class="gw-switch" id="gw-rt-enabled" role="switch" aria-checked="' + (model.enabled ? "true" : "false") + '"><span class="gw-switch-thumb"></span></button></div>' +
            '<div class="gw-stack-sm"><div class="gw-flex gw-between gw-items-center"><span class="gw-label">匹配条件（Predicates）</span>' +
            '<button type="button" class="gw-btn gw-btn-sm" id="gw-add-pred">' + Icons.plus + "添加条件</button></div>" +
            '<div id="gw-pred-list" class="gw-stack-sm"></div></div>' +
            '<div class="gw-stack-sm"><div class="gw-flex gw-between gw-items-center"><span class="gw-label">请求处理规则（Filters）</span>' +
            '<button type="button" class="gw-btn gw-btn-sm" id="gw-add-filter">' + Icons.plus + "添加规则</button></div>" +
            '<div id="gw-filter-list" class="gw-stack-sm"></div></div>' +
            '<div class="gw-stack-sm"><span class="gw-label">挂载治理插件</span><div class="gw-flex gw-wrap gw-gap-1" id="gw-rt-plugins">' +
            (pluginChips || '<span class="gw-muted" style="font-size:12px">暂无可用插件</span>') + "</div></div>";

        Shell.openDrawer({
            title: isEdit ? ("编辑路由 · " + (model.route_name || model.route_id)) : "新建路由转发管道",
            sub: "可视化编排域名路径匹配、插件链与上游目标",
            body: bodyHtml,
            footer: '<button type="button" class="gw-btn" id="gw-rt-cancel">取消</button>' +
                '<button type="button" class="gw-btn gw-btn-primary" id="gw-rt-save">' + (isEdit ? "保存更新" : "创建路由") + "</button>",
            onReady: function (body, footer) {
                var predRules = model.predicate_rules.slice();
                var filterRules = model.filter_rules.slice();
                var predBox = body.querySelector("#gw-pred-list");
                var filterBox = body.querySelector("#gw-filter-list");

                function collectFromDom(box) {
                    var out = [];
                    box.querySelectorAll("[data-rule-row]").forEach(function (row) {
                        var type = row.querySelector("[data-rule-type]").value;
                        var params = {};
                        row.querySelectorAll("[data-rule-param]").forEach(function (inp) {
                            var v = inp.value.trim();
                            if (v !== "") params[inp.getAttribute("data-rule-param")] = v;
                        });
                        out.push({ type: type, params: params });
                    });
                    return out;
                }

                function renderRules(kind) {
                    var isPred = kind === "predicate";
                    var box = isPred ? predBox : filterBox;
                    var list = isPred ? predRules : filterRules;
                    box.innerHTML = list.length === 0
                        ? '<div class="gw-well gw-muted" style="font-size:12px;text-align:center">暂无规则，可点击右上角添加</div>'
                        : list.map(function (r, i) { return renderRuleRowHtml(kind, r, i); }).join("");
                    box.querySelectorAll("[data-rule-row]").forEach(function (row) {
                        var idx = Number(row.getAttribute("data-rule-idx"));
                        row.querySelector("[data-rule-type]").addEventListener("change", function (ev) {
                            list = collectFromDom(box);
                            list[idx] = { type: ev.target.value, params: {} };
                            if (isPred) predRules = list; else filterRules = list;
                            renderRules(kind);
                        });
                        row.querySelector("[data-rule-del]").addEventListener("click", function () {
                            list = collectFromDom(box);
                            list.splice(idx, 1);
                            if (isPred) predRules = list; else filterRules = list;
                            renderRules(kind);
                        });
                    });
                }

                renderRules("predicate");
                renderRules("filter");

                body.querySelector("#gw-add-pred").addEventListener("click", function () {
                    predRules = collectFromDom(predBox);
                    predRules.push({ type: "Method", params: { methods: "GET,POST" } });
                    renderRules("predicate");
                });
                body.querySelector("#gw-add-filter").addEventListener("click", function () {
                    filterRules = collectFromDom(filterBox);
                    filterRules.push({ type: "AddRequestHeader", params: { name: "X-Gateway", value: "infra" } });
                    renderRules("filter");
                });

                var sw = body.querySelector("#gw-rt-enabled");
                sw.addEventListener("click", function () {
                    sw.setAttribute("aria-checked", sw.getAttribute("aria-checked") === "true" ? "false" : "true");
                });

                body.querySelectorAll("[data-rt-plugin]").forEach(function (cb) {
                    cb.addEventListener("change", function () {
                        cb.closest("label").className = "gw-pill " + (cb.checked ? "gw-pill-indigo" : "gw-pill-slate");
                    });
                });

                footer.querySelector("#gw-rt-cancel").addEventListener("click", function () { Shell.closeDrawer(); });
                var saveBtn = footer.querySelector("#gw-rt-save");
                saveBtn.addEventListener("click", function () {
                    var svcSelect = body.querySelector("#gw-rt-service");
                    if (!svcSelect) { Shell.toast("请先在「上游与节点」创建后端服务", "warn"); return; }
                    var pluginCodes = [];
                    body.querySelectorAll("[data-rt-plugin]:checked").forEach(function (cb) {
                        pluginCodes.push(cb.getAttribute("data-rt-plugin"));
                    });
                    var payload = {
                        id: isEdit ? model.id : null,
                        route_id: body.querySelector("#gw-rt-id").value.trim(),
                        route_name: body.querySelector("#gw-rt-name").value.trim(),
                        service_id: Number(svcSelect.value),
                        timeout_ms: Number(body.querySelector("#gw-rt-timeout").value || 3000),
                        retries: Number(body.querySelector("#gw-rt-retries").value || 0),
                        order: Number(body.querySelector("#gw-rt-order").value || 0),
                        enabled: sw.getAttribute("aria-checked") === "true",
                        predicate_rules: collectFromDom(predBox),
                        filter_rules: collectFromDom(filterBox),
                        plugin_codes: pluginCodes
                    };
                    saveBtn.disabled = true;
                    saveBtn.textContent = "保存中...";
                    Api.request("/routes", { method: "POST", body: payload }).then(function () {
                        Shell.closeDrawer();
                        Shell.toast(isEdit ? "路由已更新" : "路由创建成功", "ok");
                        Shell.refreshMeta();
                        if (typeof onSaved === "function") onSaved();
                    }).catch(function (err) {
                        saveBtn.disabled = false;
                        saveBtn.textContent = isEdit ? "保存更新" : "创建路由";
                        Shell.toast("保存失败：" + err.message, "err");
                    });
                });
            }
        });
    }

    Shell.registerView("routes", {
        mount: function (container, params, seq) {
            var self = this;
            return Promise.all([
                Api.request("/routes", { abortKey: "routes" }),
                Api.request("/services"),
                Api.request("/plugins").catch(function () { return []; })
            ]).then(function (res) {
                if (seq !== Shell.renderSeq) return;
                State.routes = Array.isArray(res[0]) ? res[0] : [];
                State.services = Array.isArray(res[1]) ? res[1] : [];
                State.plugins = Array.isArray(res[2]) ? res[2] : [];
                self.render(container);
            });
        },
        render: function (container) {
            var self = this;
            var isBento = Theme.get() === "bento";
            var svcMap = {};
            State.services.forEach(function (s) { svcMap[String(s.id)] = s; });

            var kw = routeFilter.keyword.trim().toLowerCase();
            var filtered = State.routes.filter(function (r) {
                var sum = extractRouteSummary(r);
                if (routeFilter.method !== "ALL" && sum.methods.indexOf(routeFilter.method) === -1 && sum.methods.indexOf("ANY") === -1) return false;
                if (routeFilter.status === "ON" && !r.enabled) return false;
                if (routeFilter.status === "OFF" && r.enabled) return false;
                if (!kw) return true;
                return (r.route_id + " " + r.route_name + " " + r.service_name + " " + r.uri + " " + sum.path + " " + sum.host).toLowerCase().indexOf(kw) !== -1;
            });

            var headHtml = '<div class="gw-page-head">' +
                '<div><h1 class="gw-page-title" style="margin-top:0">路由转发管道</h1>' +
                '<p class="gw-page-sub">卡片化三段式可视化管道：入口匹配 → 边缘插件治理链 → 上游目标与健康态（共 ' + State.routes.length + " 条）</p></div>" +
                '<div class="gw-flex gw-gap-2"><button type="button" class="gw-btn gw-btn-sm" id="gw-rt-reload">' + Icons.refresh + "刷新</button>" +
                '<button type="button" class="gw-btn gw-btn-primary" id="gw-rt-new">' + Icons.plus + "新建路由管道</button></div></div>";

            var barHtml = '<div class="gw-card gw-flex gw-wrap gw-between gw-items-center gw-gap-2" style="padding:12px 16px">' +
                '<div class="gw-flex gw-wrap gw-items-center gw-gap-2" style="flex:1;min-width:240px">' +
                '<input id="gw-rt-search" class="gw-input" style="max-width:310px" type="search" value="' + U.escAttr(routeFilter.keyword) + '" placeholder="搜索路由名称、域名、路径或目标上游...">' +
                '<div class="gw-segmented">' +
                ["ALL", "GET", "POST", "PUT", "PATCH", "DELETE"].map(function (m) {
                    return '<button type="button" class="gw-seg-btn' + (routeFilter.method === m ? " active" : "") + '" data-rt-method="' + m + '">' + (m === "ALL" ? "全部方法" : m) + "</button>";
                }).join("") + "</div></div>" +
                '<select id="gw-rt-status" class="gw-select" style="width:118px">' +
                '<option value="ALL"' + (routeFilter.status === "ALL" ? " selected" : "") + '>全部状态</option>' +
                '<option value="ON"' + (routeFilter.status === "ON" ? " selected" : "") + '>运行中</option>' +
                '<option value="OFF"' + (routeFilter.status === "OFF" ? " selected" : "") + ">已停用</option></select></div>";

            var listHtml = filtered.length === 0
                ? '<div class="gw-empty-box"><div style="font-weight:650">未匹配到符合条件的路由规则</div>' +
                  '<p class="gw-muted">调整筛选条件或点击右上角创建首条转发管道。</p>' +
                  '<button type="button" class="gw-btn gw-btn-primary" id="gw-rt-empty-new">' + Icons.plus + "新建路由管道</button></div>"
                : '<div class="gw-stack-md">' + filtered.map(function (r) {
                    var sum = extractRouteSummary(r);
                    var svc = svcMap[String(r.service_id)];
                    var targets = svc && Array.isArray(svc.targets) ? svc.targets : [];
                    var okCnt = targets.filter(function (t) { return t.healthy && !t.manual_down; }).length;
                    var plugins = Array.isArray(r.plugin_codes) ? r.plugin_codes : [];
                    var filters = Array.isArray(r.filter_rules) ? r.filter_rules : [];
                    var chainHtml = plugins.map(function (pid, idx) {
                        return '<span class="gw-pill mono gw-pill-violet" style="font-size:11px">' + U.esc(pid) + "</span>" +
                            (idx < plugins.length - 1 ? '<span class="gw-faint" style="font-size:11px">→</span>' : "");
                    }).join(" ");
                    var filterTags = filters.map(function (f) {
                        return '<span class="gw-pill mono gw-pill-slate" style="font-size:11px">' + U.esc(f.type) + "</span>";
                    }).join(" ");

                    return '<article class="gw-card gw-card-hover gw-stack-md" style="opacity:' + (r.enabled ? "1" : "0.62") + '">' +
                        '<div class="gw-flex gw-wrap gw-between gw-items-center gw-gap-2">' +
                        '<div class="gw-flex gw-wrap gw-items-center gw-gap-2 gw-min-w-0">' +
                        '<span class="gw-live-dot' + (r.enabled ? "" : " offline") + '"></span>' +
                        '<h3 style="font-size:15px;font-weight:750">' + U.esc(r.route_name || r.route_id) + "</h3>" +
                        sum.methods.map(function (m) { return U.methodBadge(m); }).join("") +
                        '<span class="gw-pill mono gw-pill-slate" style="font-size:11px">' + U.esc(r.route_id) + "</span></div>" +
                        '<div class="gw-flex gw-items-center gw-gap-1">' +
                        '<button type="button" class="gw-switch" data-rt-toggle="' + U.escAttr(r.id) + '" role="switch" aria-checked="' + (r.enabled ? "true" : "false") + '" title="启停路由"><span class="gw-switch-thumb"></span></button>' +
                        '<button type="button" class="gw-btn gw-btn-sm" data-rt-curl="' + U.escAttr(r.id) + '" title="复制 cURL">' + Icons.copy + "cURL</button>" +
                        '<button type="button" class="gw-btn gw-btn-sm" data-rt-edit="' + U.escAttr(r.id) + '">编辑</button>' +
                        '<button type="button" class="gw-btn gw-btn-sm" style="color:var(--gw-primary)" data-rt-debug="' + U.escAttr(r.id) + '">沙箱调试</button>' +
                        '<button type="button" class="gw-btn gw-btn-sm gw-btn-danger" data-rt-del="' + U.escAttr(r.id) + '">删除</button></div></div>' +
                        '<div class="gw-grid gw-grid-12" style="gap:12px">' +
                        '<div class="gw-col-4 gw-well">' +
                        '<div class="gw-faint" style="font-size:11px;font-weight:650;letter-spacing:.04em;text-transform:uppercase">入口匹配</div>' +
                        '<div class="mono gw-truncate" style="font-size:12.5px;font-weight:700;margin-top:4px">' + U.esc(sum.host === "*" ? "全部域名 (*)" : sum.host) + "</div>" +
                        '<div class="mono gw-truncate" style="font-size:12px;color:var(--gw-primary);margin-top:2px">' + U.esc(sum.path) + (sum.rewrite ? ' <span class="gw-faint">→ ' + U.esc(sum.rewrite) + "</span>" : "") + "</div></div>" +
                        '<div class="gw-col-4 gw-well">' +
                        '<div class="gw-faint" style="font-size:11px;font-weight:650;letter-spacing:.04em;text-transform:uppercase">插件治理链 (' + plugins.length + ")</div>" +
                        '<div class="gw-flex gw-wrap gw-items-center gw-gap-1" style="margin-top:6px">' + (chainHtml || filterTags || '<span class="gw-faint" style="font-size:12px">直通透传</span>') + "</div></div>" +
                        '<div class="gw-col-4 gw-well gw-flex gw-between gw-items-center gw-gap-2">' +
                        '<div class="gw-min-w-0">' +
                        '<div class="gw-faint" style="font-size:11px;font-weight:650;letter-spacing:.04em;text-transform:uppercase">目标上游</div>' +
                        '<div class="mono gw-truncate" style="font-size:12.5px;font-weight:700;margin-top:4px">' + U.esc(r.service_name || r.service_key) + "</div>" +
                        '<div class="mono gw-muted gw-truncate" style="font-size:11.5px;margin-top:2px">' +
                        (targets.length > 0 ? ('<span style="color:' + (okCnt === targets.length ? "var(--gw-emerald)" : "var(--gw-amber)") + '">' + okCnt + "/" + targets.length + " 在线</span> · ") : "") +
                        U.esc(r.timeout_ms || 3000) + "ms · 重试 " + U.esc(r.retries || 0) + "</div></div>" +
                        U.sparklineSvg(buildRouteTrend(r.enabled ? 120 : 0, r.enabled), r.enabled ? (isBento ? "#2563eb" : "#4f46e5") : "#94a3b8", "rt-sp-" + r.id, 30, 82) +
                        "</div></div></article>";
                }).join("") + "</div>";

            container.innerHTML = headHtml + barHtml + listHtml;

            var findRoute = function (id) { return State.routes.find(function (r) { return String(r.id) === String(id); }); };
            var reloadRoutes = function () { Shell.navigate("routes", null, true); };

            container.querySelector("#gw-rt-reload").addEventListener("click", reloadRoutes);
            container.querySelector("#gw-rt-new").addEventListener("click", function () { openRouteDrawer(null, State.services, State.plugins, reloadRoutes); });
            var emptyNew = container.querySelector("#gw-rt-empty-new");
            if (emptyNew) emptyNew.addEventListener("click", function () { openRouteDrawer(null, State.services, State.plugins, reloadRoutes); });

            var searchInp = container.querySelector("#gw-rt-search");
            searchInp.addEventListener("input", function () {
                routeFilter.keyword = searchInp.value;
                self.render(container);
                var fresh = container.querySelector("#gw-rt-search");
                if (fresh) { fresh.focus(); fresh.setSelectionRange(fresh.value.length, fresh.value.length); }
            });
            container.querySelectorAll("[data-rt-method]").forEach(function (btn) {
                btn.addEventListener("click", function () {
                    routeFilter.method = btn.getAttribute("data-rt-method");
                    self.render(container);
                });
            });
            container.querySelector("#gw-rt-status").addEventListener("change", function (ev) {
                routeFilter.status = ev.target.value;
                self.render(container);
            });
            container.querySelectorAll("[data-rt-toggle]").forEach(function (sw) {
                sw.addEventListener("click", function () {
                    var id = sw.getAttribute("data-rt-toggle");
                    var next = sw.getAttribute("aria-checked") !== "true";
                    Api.request("/routes/" + id + "/toggle", { method: "POST", body: { enabled: next } }).then(function () {
                        Shell.toast(next ? "路由已启用" : "路由已停用", "ok");
                        Shell.refreshMeta();
                        reloadRoutes();
                    }).catch(function (err) { Shell.toast("操作失败：" + err.message, "err"); });
                });
            });
            container.querySelectorAll("[data-rt-edit]").forEach(function (btn) {
                btn.addEventListener("click", function () {
                    var r = findRoute(btn.getAttribute("data-rt-edit"));
                    if (r) openRouteDrawer(r, State.services, State.plugins, reloadRoutes);
                });
            });
            container.querySelectorAll("[data-rt-curl]").forEach(function (btn) {
                btn.addEventListener("click", function () {
                    var r = findRoute(btn.getAttribute("data-rt-curl"));
                    if (!r) return;
                    U.copyText(buildCurlCommand(r)).then(function (ok) {
                        Shell.toast(ok ? "已复制 cURL 命令" : "复制失败", ok ? "ok" : "warn");
                    });
                });
            });
            container.querySelectorAll("[data-rt-debug]").forEach(function (btn) {
                btn.addEventListener("click", function () {
                    var r = findRoute(btn.getAttribute("data-rt-debug"));
                    if (!r) return;
                    var sum = extractRouteSummary(r);
                    Shell.navigate("debugger", {
                        preset: {
                            method: sum.methods[0] === "ANY" ? "GET" : sum.methods[0],
                            host: sum.host === "*" ? "api.infra.local" : sum.host,
                            path: sum.path.replace(/\*\*/g, "sample").replace(/\*/g, "1")
                        }
                    });
                });
            });
            container.querySelectorAll("[data-rt-del]").forEach(function (btn) {
                btn.addEventListener("click", function () {
                    var r = findRoute(btn.getAttribute("data-rt-del"));
                    if (!r) return;
                    Shell.confirmDanger("删除路由", "确认删除路由 " + r.route_id + "？", "确认删除").then(function (yes) {
                        if (!yes) return;
                        Api.request("/routes/" + r.id, { method: "DELETE" }).then(function () {
                            Shell.toast("路由已删除", "ok");
                            Shell.refreshMeta();
                            reloadRoutes();
                        }).catch(function (err) { Shell.toast("删除失败：" + err.message, "err"); });
                    });
                });
            });
        }
    });

    /* =====================================================================
     * 3. 上游服务与实例节点矩阵（独立集群卡 + 独立2列实例卡 + 即时权重与份额）
     * ===================================================================== */
    var upstreamState = { selectedId: null };

    function openServiceModal(svc, onSaved) {
        var isEdit = !!(svc && svc.id);
        var m = svc || {
            service_key: "",
            service_name: "",
            uri: "http://127.0.0.1:8080",
            protocol: "HTTP/2",
            lb_strategy: "WRR",
            discovery_type: "K8S_DNS",
            health_check_enabled: true,
            health_check_path: "/actuator/health",
            health_check_interval_sec: 5,
            health_check_threshold: 3
        };
        var body = '<div class="gw-grid gw-grid-2">' +
            '<label class="gw-field"><span class="gw-label">服务标识 Key *</span><input id="gw-sv-key" class="gw-input mono" value="' + U.escAttr(m.service_key) + '" placeholder="order-service"></label>' +
            '<label class="gw-field"><span class="gw-label">服务名称 *</span><input id="gw-sv-name" class="gw-input" value="' + U.escAttr(m.service_name) + '" placeholder="订单核心服务集群"></label></div>' +
            '<label class="gw-field"><span class="gw-label">默认上游 URI *</span><input id="gw-sv-uri" class="gw-input mono" value="' + U.escAttr(m.uri) + '" placeholder="http://10.0.1.12:8080"></label>' +
            '<div class="gw-grid gw-grid-3">' +
            '<label class="gw-field"><span class="gw-label">协议</span><select id="gw-sv-proto" class="gw-select">' +
            ["HTTP/2", "HTTP/1.1", "gRPC", "HTTPS", "WebSocket"].map(function (p) { return "<option" + (m.protocol === p ? " selected" : "") + ">" + p + "</option>"; }).join("") + "</select></label>" +
            '<label class="gw-field"><span class="gw-label">负载均衡</span><select id="gw-sv-lb" class="gw-select">' +
            ["WRR", "LEAST_CONN", "EWMA", "CONSISTENT_HASH"].map(function (p) { return "<option" + (m.lb_strategy === p ? " selected" : "") + ">" + p + "</option>"; }).join("") + "</select></label>" +
            '<label class="gw-field"><span class="gw-label">服务发现</span><select id="gw-sv-disc" class="gw-select">' +
            ["K8S_DNS", "NACOS", "STATIC", "EUREKA"].map(function (p) { return "<option" + (m.discovery_type === p ? " selected" : "") + ">" + p + "</option>"; }).join("") + "</select></label></div>" +
            '<div class="gw-grid gw-grid-3">' +
            '<label class="gw-field"><span class="gw-label">探活路径</span><input id="gw-sv-hcpath" class="gw-input mono" value="' + U.escAttr(m.health_check_path || "/actuator/health") + '"></label>' +
            '<label class="gw-field"><span class="gw-label">周期（秒）</span><input id="gw-sv-hcint" type="number" min="1" max="300" class="gw-input mono" value="' + U.escAttr(m.health_check_interval_sec || 5) + '"></label>' +
            '<label class="gw-field"><span class="gw-label">摘除阈值</span><input id="gw-sv-hcthr" type="number" min="1" max="20" class="gw-input mono" value="' + U.escAttr(m.health_check_threshold || 3) + '"></label></div>';

        Shell.openModal({
            title: isEdit ? ("编辑上游服务 · " + m.service_name) : "新建上游服务池",
            sub: "配置后端协议、负载均衡与主动探活参数",
            body: body,
            footer: '<button type="button" class="gw-btn" id="gw-sv-cancel">取消</button>' +
                '<button type="button" class="gw-btn gw-btn-primary" id="gw-sv-save">' + (isEdit ? "保存服务" : "创建集群") + "</button>",
            onReady: function (b, f) {
                f.querySelector("#gw-sv-cancel").addEventListener("click", function () { Shell.closeModal(); });
                var btn = f.querySelector("#gw-sv-save");
                btn.addEventListener("click", function () {
                    btn.disabled = true;
                    Api.request("/services", {
                        method: "POST",
                        body: {
                            id: isEdit ? m.id : null,
                            service_key: b.querySelector("#gw-sv-key").value.trim(),
                            service_name: b.querySelector("#gw-sv-name").value.trim(),
                            uri: b.querySelector("#gw-sv-uri").value.trim(),
                            protocol: b.querySelector("#gw-sv-proto").value,
                            lb_strategy: b.querySelector("#gw-sv-lb").value,
                            discovery_type: b.querySelector("#gw-sv-disc").value,
                            health_check_enabled: true,
                            health_check_path: b.querySelector("#gw-sv-hcpath").value.trim() || "/actuator/health",
                            health_check_interval_sec: Number(b.querySelector("#gw-sv-hcint").value || 5),
                            health_check_threshold: Number(b.querySelector("#gw-sv-hcthr").value || 3)
                        }
                    }).then(function (saved) {
                        Shell.closeModal();
                        if (saved && saved.id) upstreamState.selectedId = saved.id;
                        Shell.toast(isEdit ? "上游服务已更新" : "上游服务池已创建", "ok");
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

    function openAddTargetModal(service, onSaved) {
        Shell.openModal({
            title: "扩容后端实例 · " + service.service_name,
            sub: "新实例将按权重立即接入上游调度池",
            body: '<div class="gw-stack-sm">' +
                '<label class="gw-field"><span class="gw-label">节点地址 (IP:Port) *</span><input id="gw-tg-addr" class="gw-input mono" placeholder="10.30.12.208:8080"></label>' +
                '<div class="gw-grid gw-grid-2">' +
                '<label class="gw-field"><span class="gw-label">版本标签</span><input id="gw-tg-ver" class="gw-input mono" value="v2-canary"></label>' +
                '<label class="gw-field"><span class="gw-label">调度权重 (0-100)</span><input id="gw-tg-weight" type="number" min="0" max="100" class="gw-input mono" value="50"></label></div></div>',
            footer: '<button type="button" class="gw-btn" id="gw-tg-cancel">取消</button>' +
                '<button type="button" class="gw-btn gw-btn-primary" id="gw-tg-save">确认添加</button>',
            onReady: function (b, f) {
                f.querySelector("#gw-tg-cancel").addEventListener("click", function () { Shell.closeModal(); });
                var btn = f.querySelector("#gw-tg-save");
                btn.addEventListener("click", function () {
                    btn.disabled = true;
                    Api.request("/services/" + service.id + "/targets", {
                        method: "POST",
                        body: {
                            address: b.querySelector("#gw-tg-addr").value.trim(),
                            version_tag: b.querySelector("#gw-tg-ver").value.trim() || "v1",
                            weight: Number(b.querySelector("#gw-tg-weight").value || 50)
                        }
                    }).then(function () {
                        Shell.closeModal();
                        Shell.toast("后端实例已扩容", "ok");
                        Shell.refreshMeta();
                        if (typeof onSaved === "function") onSaved();
                    }).catch(function (err) {
                        btn.disabled = false;
                        Shell.toast("添加失败：" + err.message, "err");
                    });
                });
            }
        });
    }

    Shell.registerView("upstreams", {
        mount: function (container, params, seq) {
            var self = this;
            return Api.request("/services", { abortKey: "services" }).then(function (list) {
                if (seq !== Shell.renderSeq) return;
                State.services = Array.isArray(list) ? list : [];
                if (!upstreamState.selectedId && State.services.length > 0) {
                    upstreamState.selectedId = State.services[0].id;
                }
                self.render(container);
            });
        },
        render: function (container) {
            var self = this;
            var reload = function () { Shell.navigate("upstreams", null, true); };
            var current = State.services.find(function (s) { return String(s.id) === String(upstreamState.selectedId); }) || State.services[0] || null;
            if (current) upstreamState.selectedId = current.id;

            var headHtml = '<div class="gw-page-head">' +
                '<div><h1 class="gw-page-title" style="margin-top:0">上游服务池与实例节点矩阵</h1>' +
                '<p class="gw-page-sub">调节负载均衡策略与实例权重，随时演练后端节点宕机摘除与自愈</p></div>' +
                '<button type="button" class="gw-btn gw-btn-primary" id="gw-up-new">' + Icons.plus + "新建上游池</button></div>";

            if (State.services.length === 0) {
                container.innerHTML = headHtml + '<div class="gw-empty-box"><div style="font-weight:650">尚未配置上游服务集群</div>' +
                    '<p class="gw-muted">创建一个上游服务池并扩容后端实例节点。</p>' +
                    '<button type="button" class="gw-btn gw-btn-primary" id="gw-up-empty-new">' + Icons.plus + "新建上游池</button></div>";
                container.querySelector("#gw-up-new").addEventListener("click", function () { openServiceModal(null, reload); });
                container.querySelector("#gw-up-empty-new").addEventListener("click", function () { openServiceModal(null, reload); });
                return;
            }

            var leftCards = State.services.map(function (s) {
                var tgs = Array.isArray(s.targets) ? s.targets : [];
                var ok = tgs.filter(function (t) { return t.healthy && !t.manual_down; }).length;
                var active = current && String(current.id) === String(s.id);
                var pillCls = ok === tgs.length ? "gw-pill-emerald" : (ok === 0 ? "gw-pill-rose" : "gw-pill-amber");
                return '<button type="button" class="gw-card ' + (active ? "gw-card-selected" : "gw-card-hover") + '" data-svc-pick="' + U.escAttr(s.id) + '" style="width:100%;text-align:left;cursor:pointer;padding:15px 16px">' +
                    '<div class="gw-flex gw-between gw-items-center gw-gap-2">' +
                    '<strong class="mono gw-truncate" style="font-size:13px">' + U.esc(s.service_name || s.service_key) + "</strong>" +
                    '<span class="gw-pill mono ' + pillCls + '" style="font-size:11px">' + ok + "/" + tgs.length + " 在线</span></div>" +
                    '<div class="gw-flex gw-between mono gw-muted" style="font-size:11.5px;margin-top:8px"><span>' + U.esc(s.protocol) + " · " + U.esc(s.lb_strategy) + "</span><span>" + U.esc(s.discovery_type) + "</span></div></button>";
            }).join("");

            var targets = current && Array.isArray(current.targets) ? current.targets : [];
            var totWeight = targets.reduce(function (sum, t) {
                return sum + (t.healthy && !t.manual_down ? Number(t.weight || 0) : 0);
            }, 0);

            var targetCards = targets.length === 0
                ? '<div class="gw-card gw-muted" style="text-align:center;padding:34px">该集群暂无独立实例节点（默认转发至 ' + U.esc(current.uri) + '），点击右上角「+ 扩容实例」添加。</div>'
                : '<div class="gw-grid gw-grid-2">' + targets.map(function (t) {
                    var ok = t.healthy && !t.manual_down;
                    var share = ok && totWeight > 0 ? Math.round((Number(t.weight || 0) / totWeight) * 100) : 0;
                    var isCanary = String(t.version_tag || "").toLowerCase().indexOf("canary") !== -1;
                    return '<div class="gw-card gw-stack-sm ' + (ok ? "" : "gw-card-alert") + '">' +
                        '<div class="gw-flex gw-between gw-items-start gw-gap-2">' +
                        '<div class="gw-min-w-0"><div class="gw-flex gw-items-center gw-gap-2">' +
                        '<span class="gw-live-dot' + (ok ? "" : " offline") + '"></span>' +
                        '<strong class="mono gw-truncate" style="font-size:14px">' + U.esc(t.address) + "</strong></div>" +
                        '<div class="gw-flex gw-gap-1" style="margin-top:6px">' +
                        '<span class="gw-pill mono ' + (isCanary ? "gw-pill-amber" : "gw-pill-slate") + '" style="font-size:11px">' + U.esc(t.version_tag || "v1") + "</span>" +
                        '<span class="gw-pill ' + (ok ? "gw-pill-emerald" : "gw-pill-rose") + '" style="font-size:11px">' + (ok ? "Healthy 在线" : "已摘除") + "</span></div></div>" +
                        '<div class="gw-flex gw-gap-1"><button type="button" class="gw-btn gw-btn-sm ' + (ok ? "gw-btn-danger" : "") + '" data-tg-health="' + U.escAttr(t.id) + '" data-tg-next="' + (ok ? "false" : "true") + '">' + (ok ? "模拟宕机" : "恢复上线") + "</button>" +
                        '<button type="button" class="gw-btn gw-btn-sm gw-btn-icon" data-tg-del="' + U.escAttr(t.id) + '" title="移除实例">' + Icons.trash + "</button></div></div>" +
                        '<div class="gw-grid gw-grid-2" style="gap:8px;font-size:12px">' +
                        '<div class="gw-well" style="padding:8px 12px"><span class="gw-faint" style="display:block;font-size:11px">实时 RT</span><strong class="mono">' + (ok && t.last_latency_ms ? (t.last_latency_ms + " ms") : "--") + "</strong></div>" +
                        '<div class="gw-well" style="padding:8px 12px"><span class="gw-faint" style="display:block;font-size:11px">预计流量份额</span><strong class="mono" style="color:var(--gw-primary)">' + share + "%</strong></div></div>" +
                        '<div class="gw-stack-sm" style="gap:4px;font-size:12px">' +
                        '<div class="gw-flex gw-between"><span class="gw-muted">实例调度权重</span><strong class="mono" data-tg-wval="' + U.escAttr(t.id) + '">' + U.esc(t.weight || 0) + "</strong></div>" +
                        '<input type="range" min="0" max="100" step="5" value="' + U.escAttr(t.weight || 0) + '" class="gw-range" data-tg-range="' + U.escAttr(t.id) + '"></div></div>';
                }).join("") + "</div>";

            var rightHeader = '<div class="gw-card gw-flex gw-wrap gw-between gw-items-center gw-gap-3">' +
                '<div class="gw-min-w-0">' +
                '<div class="gw-flex gw-items-center gw-gap-2"><h2 class="mono" style="font-size:16px;font-weight:750">' + U.esc(current.service_name || current.service_key) + "</h2>" +
                '<span class="gw-pill gw-pill-indigo">' + U.esc(current.protocol) + "</span></div>" +
                '<p class="gw-muted" style="font-size:12px;margin-top:4px">服务发现：' + U.esc(current.discovery_type) + " · 探针：" + U.esc(current.health_check_path) + " / " + U.esc(current.health_check_interval_sec) + "s · 默认：" + U.esc(current.uri) + "</p></div>" +
                '<div class="gw-flex gw-wrap gw-items-center gw-gap-2">' +
                '<select id="gw-up-lb-sel" class="gw-select mono" style="width:176px">' +
                [["WRR", "WRR 加权轮询"], ["LEAST_CONN", "LEAST_CONN 最小连接"], ["EWMA", "EWMA 延迟加权"], ["CONSISTENT_HASH", "CHASH 一致性哈希"]].map(function (it) {
                    return '<option value="' + it[0] + '"' + (current.lb_strategy === it[0] ? " selected" : "") + ">" + it[1] + "</option>";
                }).join("") + "</select>" +
                '<button type="button" class="gw-btn gw-btn-sm" id="gw-up-probe">' + Icons.refresh + "探活</button>" +
                '<button type="button" class="gw-btn gw-btn-sm" id="gw-up-edit">编辑</button>' +
                '<button type="button" class="gw-btn gw-btn-sm gw-btn-primary" id="gw-up-add-tg">+ 扩容实例</button>' +
                '<button type="button" class="gw-btn gw-btn-sm gw-btn-danger" id="gw-up-del">' + Icons.trash + "</button></div></div>";

            container.innerHTML = headHtml + '<div class="gw-grid gw-grid-12">' +
                '<div class="gw-col-4 gw-stack-sm">' + leftCards + "</div>" +
                '<div class="gw-col-8 gw-stack-md">' + rightHeader + targetCards + "</div></div>";

            container.querySelector("#gw-up-new").addEventListener("click", function () { openServiceModal(null, reload); });
            container.querySelectorAll("[data-svc-pick]").forEach(function (btn) {
                btn.addEventListener("click", function () {
                    upstreamState.selectedId = btn.getAttribute("data-svc-pick");
                    self.render(container);
                });
            });
            container.querySelector("#gw-up-lb-sel").addEventListener("change", function (ev) {
                var nextLb = ev.target.value;
                var payload = Object.assign({}, current, { lb_strategy: nextLb });
                delete payload.targets;
                delete payload.route_count;
                Api.request("/services", { method: "POST", body: payload }).then(function () {
                    Shell.toast("负载均衡算法已切换为 " + nextLb, "ok");
                    Shell.refreshMeta();
                    reload();
                }).catch(function (err) { Shell.toast("更新失败：" + err.message, "err"); });
            });
            container.querySelector("#gw-up-edit").addEventListener("click", function () { openServiceModal(current, reload); });
            container.querySelector("#gw-up-add-tg").addEventListener("click", function () { openAddTargetModal(current, reload); });
            container.querySelector("#gw-up-probe").addEventListener("click", function () {
                var btn = container.querySelector("#gw-up-probe");
                btn.disabled = true;
                Api.request("/services/" + current.id + "/targets/probe", { method: "POST" }).then(function () {
                    Shell.toast("已完成全量节点 TCP/HTTP 探活", "ok");
                    reload();
                }).catch(function (err) { btn.disabled = false; Shell.toast("探活失败：" + err.message, "err"); });
            });
            container.querySelector("#gw-up-del").addEventListener("click", function () {
                Shell.confirmDanger("删除上游服务", "确认删除集群 " + current.service_name + "？", "确认删除").then(function (yes) {
                    if (!yes) return;
                    Api.request("/services/" + current.id, { method: "DELETE" }).then(function () {
                        upstreamState.selectedId = null;
                        Shell.toast("上游服务已删除", "ok");
                        Shell.refreshMeta();
                        reload();
                    }).catch(function (err) { Shell.toast("删除失败：" + err.message, "err"); });
                });
            });

            container.querySelectorAll("[data-tg-range]").forEach(function (rng) {
                var tid = rng.getAttribute("data-tg-range");
                var wval = container.querySelector('[data-tg-wval="' + tid + '"]');
                rng.addEventListener("input", function () { if (wval) wval.textContent = rng.value; });
                rng.addEventListener("change", function () {
                    var weight = Number(rng.value);
                    Api.request("/services/" + current.id + "/targets/" + tid + "/weight", {
                        method: "POST",
                        body: { weight: weight }
                    }).then(function () {
                        Shell.toast("实例权重已调整为 " + weight, "ok");
                        Shell.refreshMeta();
                        reload();
                    }).catch(function (err) { Shell.toast("更新失败：" + err.message, "err"); });
                });
            });
            container.querySelectorAll("[data-tg-health]").forEach(function (btn) {
                btn.addEventListener("click", function () {
                    var tid = btn.getAttribute("data-tg-health");
                    var nextHealthy = btn.getAttribute("data-tg-next") === "true";
                    Api.request("/services/" + current.id + "/targets/" + tid + "/health", {
                        method: "POST",
                        body: { healthy: nextHealthy }
                    }).then(function () {
                        Shell.toast(nextHealthy ? "实例已恢复上线" : "已模拟摘除该实例", nextHealthy ? "ok" : "warn");
                        Shell.refreshMeta();
                        reload();
                    }).catch(function (err) { Shell.toast("操作失败：" + err.message, "err"); });
                });
            });
            container.querySelectorAll("[data-tg-del]").forEach(function (btn) {
                btn.addEventListener("click", function () {
                    var tid = btn.getAttribute("data-tg-del");
                    Shell.confirmDanger("移除实例节点", "确认从集群中移除该后端实例？", "确认移除").then(function (yes) {
                        if (!yes) return;
                        Api.request("/services/" + current.id + "/targets/" + tid, { method: "DELETE" }).then(function () {
                            Shell.toast("实例已移除", "ok");
                            Shell.refreshMeta();
                            reload();
                        }).catch(function (err) { Shell.toast("移除失败：" + err.message, "err"); });
                    });
                });
            });
        }
    });
})();
