(function () {
    "use strict";

    var PAGE = document.body.dataset.page;
    if (PAGE !== "topology") return;

    var NS = "http://www.w3.org/2000/svg";
    var NODE_W = 242;
    var NODE_H = 78;
    var LAYER_GAP = 370;
    var NODE_GAP = 42;
    var SLOW_LATENCY_MS = 300;
    var VERY_SLOW_LATENCY_MS = 1000;
    var MIN_SCALE = 0.35;
    var MAX_SCALE = 2.2;

    var THEME_PALETTES = {
        default: {
            cardRx: 13,
            badgeRx: 9,
            cardShadowColor: "rgba(15, 23, 42, 0.08)",
            cardShadowBlur: "6",
            ok: "#3b82f6",
            okFlow: "#bfdbfe",
            okText: "#1d4ed8",
            slow: "#d97706",
            slowFlow: "#fde68a",
            slowText: "#b45309",
            err: "#c9372c",
            errFlow: "#fca5a5",
            errText: "#b42318",
            healthy: "#178a58",
            ringTrack: "#e2e8f0",
            errPillBg: "#fee2e2",
            errPillStroke: "#fecaca",
            roles: {
                in: { label: "入口", color: "#1f66d3", softBg: "#eaf2ff", stroke: "#bfdbfe" },
                mid: { label: "中间", color: "#d97706", softBg: "#fef3e2", stroke: "#fde68a" },
                out: { label: "终端", color: "#159b68", softBg: "#e6f7ef", stroke: "#bbf7d0" }
            }
        },
        google: {
            cardRx: 8,
            badgeRx: 4,
            cardShadowColor: "rgba(60, 64, 67, 0.14)",
            cardShadowBlur: "3.5",
            ok: "#4285f4",
            okFlow: "#aecbfa",
            okText: "#1967d2",
            slow: "#f9ab00",
            slowFlow: "#fde293",
            slowText: "#b06000",
            err: "#d93025",
            errFlow: "#f6aea9",
            errText: "#c5221f",
            healthy: "#188038",
            ringTrack: "#e8eaed",
            errPillBg: "#fce8e6",
            errPillStroke: "#fad2cf",
            roles: {
                in: { label: "入口", color: "#1a73e8", softBg: "#e8f0fe", stroke: "#d2e3fc" },
                mid: { label: "中间", color: "#e37400", softBg: "#fef7e0", stroke: "#fde293" },
                out: { label: "终端", color: "#188038", softBg: "#e6f4ea", stroke: "#ceead6" }
            }
        }
    };

    function getPalette() {
        var theme = document.documentElement.getAttribute("data-theme");
        return THEME_PALETTES[theme] || THEME_PALETTES.default;
    }

    var dom = {
        toast: document.getElementById("toast"),
        stage: document.getElementById("topo-stage"),
        canvas: document.getElementById("topo-canvas"),
        topoBody: document.getElementById("topo-body"),
        topoLabel: document.getElementById("topo-label"),
        topoTableLabel: document.getElementById("topo-table-label"),
        filterInput: document.getElementById("filter-service"),
        errorToggle: document.getElementById("toggle-error-only"),
        refreshBtn: document.getElementById("refresh"),
        statServices: document.getElementById("stat-services"),
        statServicesNote: document.getElementById("stat-services-note"),
        statLinks: document.getElementById("stat-links"),
        statLinksNote: document.getElementById("stat-links-note"),
        statCalls: document.getElementById("stat-calls"),
        statAvgLatency: document.getElementById("stat-avg-latency"),
        statErrRate: document.getElementById("stat-err-rate"),
        statErrNote: document.getElementById("stat-err-note"),
        zoomIn: document.getElementById("zoom-in"),
        zoomOut: document.getElementById("zoom-out"),
        zoomFit: document.getElementById("zoom-fit"),
        zoomReset: document.getElementById("zoom-reset"),
        zoomLevel: document.getElementById("zoom-level"),
        inspector: document.getElementById("topo-inspector"),
        inspectorBadge: document.getElementById("inspector-badge"),
        inspectorTitle: document.getElementById("inspector-title"),
        inspectorBody: document.getElementById("inspector-body"),
        inspectorClose: document.getElementById("inspector-close"),
        loadingEl: document.getElementById("topo-loading"),
        errorEl: document.getElementById("topo-error"),
        errorMsg: document.getElementById("topo-error-msg"),
        retryBtn: document.getElementById("topo-retry"),
        emptyEl: document.getElementById("empty"),
        emptyText: document.getElementById("empty-text"),
        emptyReset: document.getElementById("empty-reset")
    };

    var state = {
        allLinks: [],
        filteredLinks: [],
        minutes: 0,
        query: "",
        errorOnly: false,
        layoutMode: "layered",
        customPositions: {},
        viewport: { x: 0, y: 0, scale: 1 },
        selection: null,
        requestSeq: 0,
        abortController: null,
        toastTimer: null,
        graph: null
    };

    /* ── 通用工具 ───────────────────────────────────────────── */
    function escapeHtml(value) {
        return String(value == null ? "" : value)
            .replace(/&/g, "&amp;")
            .replace(/</g, "&lt;")
            .replace(/>/g, "&gt;")
            .replace(/"/g, "&quot;")
            .replace(/'/g, "&#39;");
    }

    function showToast(message, isError) {
        if (!dom.toast) return;
        dom.toast.textContent = message;
        dom.toast.classList.toggle("error", !!isError);
        dom.toast.classList.add("show");
        if (state.toastTimer) clearTimeout(state.toastTimer);
        state.toastTimer = setTimeout(function () {
            dom.toast.classList.remove("show");
        }, 2600);
    }

    function shortName(name) {
        return String(name || "").replace(/^infra-trace-/, "").replace(/^infra-/, "");
    }

    function truncateText(text, maxLen) {
        var str = String(text || "");
        return str.length > maxLen ? str.slice(0, maxLen - 1) + "…" : str;
    }

    function formatCount(num) {
        var n = Number(num) || 0;
        if (n >= 1000000) return (n / 1000000).toFixed(1) + "M";
        if (n >= 10000) return (n / 1000).toFixed(1) + "k";
        return String(n);
    }

    function formatLatency(ms) {
        var val = Number(ms);
        if (!isFinite(val)) return "-";
        if (val >= 1000) return (val / 1000).toFixed(2) + "s";
        return (val >= 100 ? val.toFixed(0) : val.toFixed(1)) + "ms";
    }

    function formatPercent(err, total) {
        if (!total) return "0.0%";
        return ((err / total) * 100).toFixed(1) + "%";
    }

    function edgeId(source, target) {
        return source + "->" + target;
    }

    function svgEl(tag, attrs) {
        var node = document.createElementNS(NS, tag);
        if (attrs) {
            Object.keys(attrs).forEach(function (k) {
                node.setAttribute(k, String(attrs[k]));
            });
        }
        return node;
    }

    function svgText(content, attrs) {
        var node = svgEl("text", attrs);
        node.textContent = content;
        return node;
    }

    function clamp(val, min, max) {
        return Math.max(min, Math.min(max, val));
    }

    /* ── 覆盖状态控制 ───────────────────────────────────────── */
    function setOverlayState(mode, message) {
        dom.loadingEl.hidden = mode !== "loading";
        dom.errorEl.hidden = mode !== "error";
        dom.emptyEl.hidden = mode !== "empty";
        if (mode === "error") {
            dom.errorMsg.textContent = message || "加载拓扑失败";
        }
        if (mode === "empty") {
            var hasFilter = !!(state.query || state.errorOnly);
            dom.emptyText.textContent = hasFilter
                ? "当前筛选条件下暂无匹配的调用链路"
                : "当前时间范围内暂无跨服务调用数据";
            dom.emptyReset.hidden = !hasFilter;
        }
    }

    /* ── 拓扑建模与双布局算法 ───────────────────────────────── */
    function analyzeGraph(links) {
        var serviceSet = {};
        links.forEach(function (l) {
            serviceSet[l.source] = true;
            serviceSet[l.target] = true;
        });
        var services = Object.keys(serviceSet).sort();

        var incoming = {};
        var outgoing = {};
        var stats = {};
        services.forEach(function (s) {
            incoming[s] = [];
            outgoing[s] = [];
            stats[s] = {
                inCalls: 0,
                outCalls: 0,
                inErrors: 0,
                outErrors: 0,
                inDurationTotal: 0,
                outDurationTotal: 0,
                totalCalls: 0,
                errorCount: 0,
                errorRate: 0,
                avgLatency: 0
            };
        });

        var reverseLookup = {};
        links.forEach(function (l) {
            outgoing[l.source].push(l);
            incoming[l.target].push(l);
            reverseLookup[edgeId(l.source, l.target)] = true;

            var sOut = stats[l.source];
            sOut.outCalls += l.callCount;
            sOut.outErrors += l.errorCount;
            sOut.outDurationTotal += l.avgDurationMillis * l.callCount;

            var sIn = stats[l.target];
            sIn.inCalls += l.callCount;
            sIn.inErrors += l.errorCount;
            sIn.inDurationTotal += l.avgDurationMillis * l.callCount;
        });

        var roles = {};
        services.forEach(function (s) {
            var hasIn = incoming[s].length > 0;
            var hasOut = outgoing[s].length > 0;
            roles[s] = !hasIn ? "in" : (!hasOut ? "out" : "mid");

            var st = stats[s];
            st.totalCalls = st.inCalls + st.outCalls;
            st.errorCount = st.inCalls > 0 ? st.inErrors : st.outErrors;
            var baseCalls = st.inCalls > 0 ? st.inCalls : st.outCalls;
            st.errorRate = baseCalls > 0 ? st.errorCount / baseCalls : 0;
            st.avgLatency = st.inCalls > 0
                ? st.inDurationTotal / st.inCalls
                : (st.outCalls > 0 ? st.outDurationTotal / st.outCalls : 0);
        });

        var layers = computeLayers(services, incoming, outgoing);
        var positions = state.layoutMode === "radial"
            ? computeRadialPositions(services, roles)
            : computeLayeredPositions(services, layers, incoming);

        Object.keys(state.customPositions).forEach(function (svc) {
            if (positions[svc]) {
                positions[svc] = {
                    x: state.customPositions[svc].x,
                    y: state.customPositions[svc].y
                };
            }
        });

        return {
            services: services,
            roles: roles,
            incoming: incoming,
            outgoing: outgoing,
            stats: stats,
            layers: layers,
            positions: positions,
            reverseLookup: reverseLookup
        };
    }

    function computeLayers(services, incoming, outgoing) {
        var layerOf = {};
        function dfs(svc, depth, visiting) {
            if (visiting[svc]) return;
            if (layerOf[svc] !== undefined && layerOf[svc] >= depth) return;
            layerOf[svc] = depth;
            visiting[svc] = true;
            outgoing[svc].forEach(function (edge) {
                dfs(edge.target, depth + 1, visiting);
            });
            delete visiting[svc];
        }

        services.forEach(function (s) {
            if (incoming[s].length === 0) dfs(s, 0, {});
        });
        services.forEach(function (s) {
            if (layerOf[s] === undefined) dfs(s, 0, {});
        });
        return layerOf;
    }

    function computeLayeredPositions(services, layerOf, incoming) {
        var buckets = {};
        var maxLayer = 0;
        services.forEach(function (s) {
            var L = layerOf[s] || 0;
            if (L > maxLayer) maxLayer = L;
            if (!buckets[L]) buckets[L] = [];
            buckets[L].push(s);
        });

        var orderIndex = {};
        for (var L = 0; L <= maxLayer; L++) {
            var list = buckets[L] || [];
            if (L > 0) {
                list.sort(function (a, b) {
                    var ba = barycenter(a, incoming, orderIndex);
                    var bb = barycenter(b, incoming, orderIndex);
                    if (ba !== bb) return ba - bb;
                    return a.localeCompare(b);
                });
            }
            list.forEach(function (svc, idx) {
                orderIndex[svc] = idx;
            });
        }

        var positions = {};
        for (var col = 0; col <= maxLayer; col++) {
            var colNodes = buckets[col] || [];
            var totalH = colNodes.length * NODE_H + Math.max(0, colNodes.length - 1) * NODE_GAP;
            var startY = -totalH / 2 + NODE_H / 2;
            var x = col * LAYER_GAP;
            colNodes.forEach(function (svc, i) {
                positions[svc] = {
                    x: x,
                    y: startY + i * (NODE_H + NODE_GAP)
                };
            });
        }
        return positions;
    }

    function barycenter(svc, incoming, orderIndex) {
        var parents = incoming[svc] || [];
        var sum = 0;
        var count = 0;
        parents.forEach(function (edge) {
            if (orderIndex[edge.source] !== undefined) {
                sum += orderIndex[edge.source];
                count++;
            }
        });
        return count ? sum / count : 9999;
    }

    function computeRadialPositions(services, roles) {
        var roleOrder = { in: 0, mid: 1, out: 2 };
        var ordered = services.slice().sort(function (a, b) {
            var diff = roleOrder[roles[a]] - roleOrder[roles[b]];
            return diff !== 0 ? diff : a.localeCompare(b);
        });

        var positions = {};
        var n = ordered.length;
        if (n === 1) {
            positions[ordered[0]] = { x: 0, y: 0 };
            return positions;
        }

        var radiusX = Math.max(250, n * 58);
        var radiusY = Math.max(195, n * 44);
        ordered.forEach(function (svc, idx) {
            var angle = -Math.PI / 2 + (idx / n) * Math.PI * 2;
            positions[svc] = {
                x: Math.cos(angle) * radiusX,
                y: Math.sin(angle) * radiusY
            };
        });
        return positions;
    }

    /* ── 边路径与色彩语义计算 ───────────────────────────────── */
    function edgeVisualMeta(link) {
        var pal = getPalette();
        if (link.errorCount > 0) {
            return {
                kind: "err",
                stroke: pal.err,
                flow: pal.errFlow,
                marker: "url(#topo-arr-err)",
                pillTextColor: pal.errText
            };
        }
        if (link.avgDurationMillis >= SLOW_LATENCY_MS) {
            return {
                kind: "slow",
                stroke: pal.slow,
                flow: pal.slowFlow,
                marker: "url(#topo-arr-slow)",
                pillTextColor: pal.slowText
            };
        }
        return {
            kind: "ok",
            stroke: pal.ok,
            flow: pal.okFlow,
            marker: "url(#topo-arr-ok)",
            pillTextColor: pal.okText
        };
    }

    function computeEdgeGeometry(link, graph) {
        var p1 = graph.positions[link.source];
        var p2 = graph.positions[link.target];
        var dx = p2.x - p1.x;
        var dy = p2.y - p1.y;
        var hasReverse = !!graph.reverseLookup[edgeId(link.target, link.source)];

        var x1, y1, x2, y2, cp1x, cp1y, cp2x, cp2y;

        if (state.layoutMode === "radial" || Math.abs(dx) < NODE_W * 0.55) {
            var angle = Math.atan2(dy, dx);
            var startAnchor = rectBorderPoint(p1, angle, NODE_W / 2 + 4, NODE_H / 2 + 4);
            var endAnchor = rectBorderPoint(p2, angle + Math.PI, NODE_W / 2 + 6, NODE_H / 2 + 6);
            x1 = startAnchor.x;
            y1 = startAnchor.y;
            x2 = endAnchor.x;
            y2 = endAnchor.y;

            var dist = Math.hypot(x2 - x1, y2 - y1) || 1;
            var nx = -(y2 - y1) / dist;
            var ny = (x2 - x1) / dist;
            var curveOffset = hasReverse ? 42 : 16;
            cp1x = x1 + (x2 - x1) * 0.35 + nx * curveOffset;
            cp1y = y1 + (y2 - y1) * 0.35 + ny * curveOffset;
            cp2x = x1 + (x2 - x1) * 0.65 + nx * curveOffset;
            cp2y = y1 + (y2 - y1) * 0.65 + ny * curveOffset;
        } else {
            var forward = dx >= 0;
            x1 = p1.x + (forward ? NODE_W / 2 + 4 : -(NODE_W / 2 + 4));
            y1 = p1.y;
            x2 = p2.x + (forward ? -(NODE_W / 2 + 6) : NODE_W / 2 + 6);
            y2 = p2.y;

            var spanX = Math.max(70, Math.abs(x2 - x1) * 0.45);
            var dir = forward ? 1 : -1;
            var layerSpan = Math.abs((graph.layers[link.target] || 0) - (graph.layers[link.source] || 0));
            var arcBias = 0;

            if (hasReverse) {
                arcBias = forward ? -46 : 46;
            } else if (layerSpan > 1 && Math.abs(dy) < 40) {
                arcBias = -58;
            }

            cp1x = x1 + dir * spanX;
            cp1y = y1 + arcBias;
            cp2x = x2 - dir * spanX;
            cp2y = y2 + arcBias;
        }

        var path = "M" + x1.toFixed(1) + "," + y1.toFixed(1) +
            " C" + cp1x.toFixed(1) + "," + cp1y.toFixed(1) +
            " " + cp2x.toFixed(1) + "," + cp2y.toFixed(1) +
            " " + x2.toFixed(1) + "," + y2.toFixed(1);

        // 三次贝塞尔曲线 t=0.5 中点坐标
        var midX = 0.125 * x1 + 0.375 * cp1x + 0.375 * cp2x + 0.125 * x2;
        var midY = 0.125 * y1 + 0.375 * cp1y + 0.375 * cp2y + 0.125 * y2;

        return { path: path, midX: midX, midY: midY };
    }

    function rectBorderPoint(center, angle, rx, ry) {
        var cos = Math.cos(angle);
        var sin = Math.sin(angle);
        var tx = Math.abs(cos) > 1e-4 ? rx / Math.abs(cos) : 1e9;
        var ty = Math.abs(sin) > 1e-4 ? ry / Math.abs(sin) : 1e9;
        var t = Math.min(tx, ty);
        return { x: center.x + cos * t, y: center.y + sin * t };
    }

    /* ── 汇总 KPI 渲染 ──────────────────────────────────────── */
    function renderSummary(links, graph) {
        if (!links.length) {
            dom.statServices.textContent = "0";
            dom.statServicesNote.textContent = "无匹配服务节点";
            dom.statLinks.textContent = "0";
            dom.statLinksNote.textContent = "无跨服务调用边";
            dom.statCalls.textContent = "0";
            dom.statAvgLatency.textContent = "加权平均耗时 -";
            dom.statErrRate.textContent = "0.0%";
            dom.statErrNote.textContent = "异常调用 0 次";
            return;
        }

        var inCnt = 0, midCnt = 0, outCnt = 0;
        graph.services.forEach(function (s) {
            if (graph.roles[s] === "in") inCnt++;
            else if (graph.roles[s] === "out") outCnt++;
            else midCnt++;
        });

        var totalCalls = 0;
        var totalErrors = 0;
        var totalDuration = 0;
        var errEdgeCnt = 0;
        links.forEach(function (l) {
            totalCalls += l.callCount;
            totalErrors += l.errorCount;
            totalDuration += l.avgDurationMillis * l.callCount;
            if (l.errorCount > 0) errEdgeCnt++;
        });

        var weightedLatency = totalCalls > 0 ? totalDuration / totalCalls : 0;
        dom.statServices.textContent = String(graph.services.length);
        dom.statServicesNote.textContent = "入口 " + inCnt + " · 中间 " + midCnt + " · 终端 " + outCnt;
        dom.statLinks.textContent = String(links.length);
        dom.statLinksNote.textContent = errEdgeCnt > 0 ? "含 " + errEdgeCnt + " 条异常依赖边" : "全部依赖边运行健康";
        dom.statCalls.textContent = formatCount(totalCalls);
        dom.statAvgLatency.textContent = "加权平均耗时 " + formatLatency(weightedLatency);
        dom.statErrRate.textContent = formatPercent(totalErrors, totalCalls);
        dom.statErrNote.textContent = "异常调用 " + formatCount(totalErrors) + " 次";
    }

    /* ── SVG 主渲染 ─────────────────────────────────────────── */
    function renderTopology(shouldFit) {
        var links = state.filteredLinks;
        dom.canvas.innerHTML = "";
        dom.topoBody.innerHTML = "";

        if (!links.length) {
            state.graph = null;
            renderSummary([], null);
            closeInspector();
            dom.topoLabel.textContent = "暂无可视化拓扑数据";
            dom.topoTableLabel.textContent = "当前无调用明细记录";
            setOverlayState("empty");
            return;
        }

        setOverlayState("data");
        var graph = analyzeGraph(links);
        renderSummary(links, graph);

        dom.topoLabel.textContent = "共 " + graph.services.length + " 个服务节点 · " + links.length + " 条跨服务依赖";
        dom.topoTableLabel.textContent = "共 " + links.length + " 条记录 · 悬停或点击行可在拓扑图中同步高亮定位";

        var svg = svgEl("svg", { class: "topo-svg" });
        var defs = buildSvgDefs();
        svg.appendChild(defs);

        var viewportGroup = svgEl("g", { class: "topo-viewport" });
        var edgesLayer = svgEl("g", { class: "topo-edges-layer" });
        var nodesLayer = svgEl("g", { class: "topo-nodes-layer" });
        viewportGroup.appendChild(edgesLayer);
        viewportGroup.appendChild(nodesLayer);
        svg.appendChild(viewportGroup);

        var maxCalls = Math.max.apply(null, links.map(function (l) { return l.callCount; })) || 1;
        var maxLatency = Math.max.apply(null, links.map(function (l) { return l.avgDurationMillis; })) || 1;

        graph.svg = svg;
        graph.viewportGroup = viewportGroup;
        graph.links = links;
        graph.edgeElements = {};
        graph.nodeElements = {};
        graph.rowElements = {};

        links.forEach(function (link) {
            var id = edgeId(link.source, link.target);
            var edgeRef = createEdgeElement(link, graph, maxCalls);
            edgesLayer.appendChild(edgeRef.group);
            graph.edgeElements[id] = edgeRef;

            var tr = createTableRow(link, graph, maxLatency);
            dom.topoBody.appendChild(tr);
            graph.rowElements[id] = tr;
        });

        graph.services.forEach(function (svc) {
            var nodeG = createNodeElement(svc, graph);
            nodesLayer.appendChild(nodeG);
            graph.nodeElements[svc] = nodeG;
        });

        dom.canvas.appendChild(svg);
        state.graph = graph;
        bindCanvasPanAndZoom(svg);

        // 保留有效选中状态，或清理失效选中
        if (state.selection) {
            var valid = state.selection.type === "node"
                ? !!graph.nodeElements[state.selection.id]
                : !!graph.edgeElements[state.selection.id];
            if (valid) {
                applySelectionVisuals();
                renderInspector();
            } else {
                closeInspector();
            }
        }

        if (shouldFit) {
            fitToView();
        } else {
            applyViewportTransform();
        }
    }

    function buildSvgDefs() {
        var defs = svgEl("defs");
        var pal = getPalette();

        var markers = [
            { id: "topo-arr-ok", color: pal.ok },
            { id: "topo-arr-slow", color: pal.slow },
            { id: "topo-arr-err", color: pal.err }
        ];
        markers.forEach(function (m) {
            var marker = svgEl("marker", {
                id: m.id,
                viewBox: "0 0 10 10",
                refX: "8.2",
                refY: "5",
                markerWidth: "5.5",
                markerHeight: "5.5",
                orient: "auto"
            });
            marker.appendChild(svgEl("path", { d: "M0.5,1.2 L9,5 L0.5,8.8 L2.4,5 Z", fill: m.color }));
            defs.appendChild(marker);
        });

        var cardShadow = svgEl("filter", { id: "topo-card-shadow", x: "-14%", y: "-18%", width: "128%", height: "148%" });
        cardShadow.appendChild(svgEl("feDropShadow", {
            dx: "0", dy: "2.5", stdDeviation: pal.cardShadowBlur, "flood-color": pal.cardShadowColor
        }));
        defs.appendChild(cardShadow);

        var pillShadow = svgEl("filter", { id: "topo-pill-shadow", x: "-20%", y: "-30%", width: "140%", height: "180%" });
        pillShadow.appendChild(svgEl("feDropShadow", {
            dx: "0", dy: "1.5", stdDeviation: "2", "flood-color": pal.cardShadowColor
        }));
        defs.appendChild(pillShadow);

        var clip = svgEl("clipPath", { id: "topo-node-clip" });
        clip.appendChild(svgEl("rect", { x: 0, y: 0, width: NODE_W, height: NODE_H, rx: pal.cardRx }));
        defs.appendChild(clip);

        return defs;
    }

    function createEdgeElement(link, graph, maxCalls) {
        var id = edgeId(link.source, link.target);
        var meta = edgeVisualMeta(link);
        var geom = computeEdgeGeometry(link, graph);
        var strokeW = 1.7 + Math.log1p(link.callCount) / Math.log1p(maxCalls) * 2.5;

        var g = svgEl("g", {
            class: "topo-link-g" + (link.errorCount > 0 ? " is-error" : ""),
            "data-edge-id": id
        });

        var hitPath = svgEl("path", { d: geom.path, class: "topo-link-hit" });
        var mainPath = svgEl("path", {
            d: geom.path,
            stroke: meta.stroke,
            "stroke-width": strokeW.toFixed(2),
            "marker-end": meta.marker,
            class: "topo-link-main"
        });
        var flowPath = svgEl("path", {
            d: geom.path,
            stroke: meta.flow,
            "stroke-width": Math.max(1.2, strokeW * 0.45).toFixed(2),
            "stroke-dasharray": "5,19",
            class: "topo-link-flow"
        });

        var pillLabel = link.errorCount > 0
            ? formatCount(link.callCount) + "次 · " + formatCount(link.errorCount) + "错"
            : formatCount(link.callCount) + "次 · " + formatLatency(link.avgDurationMillis);
        var pillW = Math.max(72, pillLabel.length * 6.5 + 18);
        var pillH = 21;

        var pillG = svgEl("g", {
            class: "topo-edge-pill",
            transform: "translate(" + (geom.midX - pillW / 2).toFixed(1) + "," + (geom.midY - pillH / 2).toFixed(1) + ")",
            filter: "url(#topo-pill-shadow)"
        });
        pillG.appendChild(svgEl("rect", {
            width: pillW,
            height: pillH,
            rx: pillH / 2,
            class: "topo-edge-pill-bg"
        }));
        pillG.appendChild(svgText(pillLabel, {
            x: pillW / 2,
            y: pillH / 2 + 3.5,
            "text-anchor": "middle",
            fill: meta.pillTextColor,
            class: "topo-edge-pill-text"
        }));

        g.appendChild(hitPath);
        g.appendChild(mainPath);
        g.appendChild(flowPath);
        g.appendChild(pillG);

        g.addEventListener("mouseenter", function () {
            if (!state.selection) highlightEdge(id);
        });
        g.addEventListener("mouseleave", function () {
            if (!state.selection) clearHighlights();
        });
        g.addEventListener("click", function (ev) {
            ev.stopPropagation();
            selectEdge(id);
        });

        return {
            link: link,
            group: g,
            hitPath: hitPath,
            mainPath: mainPath,
            flowPath: flowPath,
            pillG: pillG,
            pillW: pillW,
            pillH: pillH
        };
    }

    function createNodeElement(svc, graph) {
        var pal = getPalette();
        var pos = graph.positions[svc];
        var role = graph.roles[svc];
        var roleInfo = pal.roles[role];
        var st = graph.stats[svc];
        var hasErr = st.errorCount > 0;

        var g = svgEl("g", {
            class: "topo-node" + (hasErr ? " has-error" : ""),
            "data-node-id": svc,
            transform: "translate(" + (pos.x - NODE_W / 2).toFixed(1) + "," + (pos.y - NODE_H / 2).toFixed(1) + ")"
        });

        var title = svgEl("title");
        title.textContent = svc + " (" + roleInfo.label + ")\n总调用: " + st.totalCalls +
            " | 异常率: " + (st.errorRate * 100).toFixed(1) + "% | 平均耗时: " + formatLatency(st.avgLatency);
        g.appendChild(title);

        // 主白底浮雕卡片
        g.appendChild(svgEl("rect", {
            width: NODE_W,
            height: NODE_H,
            rx: pal.cardRx,
            class: "topo-node-card",
            filter: "url(#topo-card-shadow)"
        }));

        // 顶部柔和角色色条（贴合圆角裁剪）
        var topStrip = svgEl("rect", {
            x: 0, y: 0, width: NODE_W, height: 3.5,
            fill: hasErr ? pal.err : roleInfo.color,
            "clip-path": "url(#topo-node-clip)"
        });
        g.appendChild(topStrip);

        // 左右连接锚点（分层模式下展示）
        if (state.layoutMode === "layered") {
            if (graph.incoming[svc].length > 0) {
                g.appendChild(svgEl("circle", { cx: 0, cy: NODE_H / 2, r: 4, class: "topo-node-port" }));
            }
            if (graph.outgoing[svc].length > 0) {
                g.appendChild(svgEl("circle", { cx: NODE_W, cy: NODE_H / 2, r: 4, class: "topo-node-port" }));
            }
        }

        // 左侧环形健康度指示器（Donut Ring）
        var ringCx = 35;
        var ringCy = NODE_H / 2 + 1;
        var ringR = 18;
        var circ = 2 * Math.PI * ringR;
        var errArc = clamp(st.errorRate, 0, 1) * circ;
        var okArc = Math.max(0, circ - errArc);

        g.appendChild(svgEl("circle", {
            cx: ringCx, cy: ringCy, r: ringR,
            fill: roleInfo.softBg,
            stroke: pal.ringTrack,
            "stroke-width": 3.4
        }));

        if (okArc > 0.5) {
            g.appendChild(svgEl("circle", {
                cx: ringCx, cy: ringCy, r: ringR,
                fill: "none",
                stroke: hasErr ? pal.healthy : roleInfo.color,
                "stroke-width": 3.4,
                "stroke-dasharray": okArc.toFixed(2) + " " + circ.toFixed(2),
                transform: "rotate(-90 " + ringCx + " " + ringCy + ")"
            }));
        }
        if (errArc > 0.5) {
            g.appendChild(svgEl("circle", {
                cx: ringCx, cy: ringCy, r: ringR,
                fill: "none",
                stroke: pal.err,
                "stroke-width": 3.6,
                "stroke-dasharray": errArc.toFixed(2) + " " + circ.toFixed(2),
                "stroke-dashoffset": (-okArc).toFixed(2),
                transform: "rotate(-90 " + ringCx + " " + ringCy + ")"
            }));
        }

        // 中心角色矢量图标
        g.appendChild(buildRoleIcon(role, ringCx, ringCy, roleInfo.color));

        // 服务名（右上配角色徽标）
        var displayName = truncateText(shortName(svc), 14);
        g.appendChild(svgText(displayName, {
            x: 64,
            y: 31,
            class: "topo-node-name"
        }));

        var badgeW = 32;
        var badgeX = NODE_W - badgeW - 12;
        g.appendChild(svgEl("rect", {
            x: badgeX,
            y: 17,
            width: badgeW,
            height: 18,
            rx: pal.badgeRx,
            fill: roleInfo.softBg,
            stroke: roleInfo.stroke,
            "stroke-width": 1
        }));
        g.appendChild(svgText(roleInfo.label, {
            x: badgeX + badgeW / 2,
            y: 29,
            "text-anchor": "middle",
            fill: roleInfo.color,
            class: "topo-node-role-text"
        }));

        // 第二行微指标：调用量 · 均耗
        var metaText = formatCount(st.totalCalls) + "次 · " + formatLatency(st.avgLatency);
        g.appendChild(svgText(metaText, {
            x: 64,
            y: 55,
            class: "topo-node-meta"
        }));

        // 右下状态指示（异常胶囊或健康绿点）
        if (hasErr) {
            var errLabel = (st.errorRate * 100).toFixed(1) + "%";
            var errW = Math.max(40, errLabel.length * 6.5 + 14);
            var errX = NODE_W - errW - 12;
            g.appendChild(svgEl("rect", {
                x: errX,
                y: 43,
                width: errW,
                height: 17,
                rx: pal.badgeRx,
                fill: pal.errPillBg,
                stroke: pal.errPillStroke,
                "stroke-width": 1
            }));
            g.appendChild(svgText(errLabel, {
                x: errX + errW / 2,
                y: 54.5,
                "text-anchor": "middle",
                class: "topo-node-err-text"
            }));
        } else {
            g.appendChild(svgEl("circle", {
                cx: NODE_W - 18,
                cy: 51.5,
                r: 3.5,
                fill: pal.healthy
            }));
        }

        bindNodeInteractions(g, svc);
        return g;
    }

    function buildRoleIcon(role, cx, cy, color) {
        var g = svgEl("g", {
            transform: "translate(" + (cx - 8) + "," + (cy - 8) + ")",
            fill: "none",
            stroke: color,
            "stroke-width": "1.7",
            "stroke-linecap": "round",
            "stroke-linejoin": "round"
        });
        if (role === "in") {
            g.appendChild(svgEl("path", { d: "M2.5 8h9" }));
            g.appendChild(svgEl("path", { d: "M8.5 4.5 12 8l-3.5 3.5" }));
            g.appendChild(svgEl("path", { d: "M13.5 3.5v9" }));
        } else if (role === "out") {
            g.appendChild(svgEl("ellipse", { cx: 8, cy: 4.5, rx: 4.8, ry: 2 }));
            g.appendChild(svgEl("path", { d: "M3.2 4.5v7c0 1.1 2.15 2 4.8 2s4.8-.9 4.8-2v-7" }));
            g.appendChild(svgEl("path", { d: "M3.2 8c0 1.1 2.15 2 4.8 2s4.8-.9 4.8-2" }));
        } else {
            g.appendChild(svgEl("rect", { x: 2.5, y: 2.5, width: 4.5, height: 4.5, rx: 1 }));
            g.appendChild(svgEl("rect", { x: 9, y: 9, width: 4.5, height: 4.5, rx: 1 }));
            g.appendChild(svgEl("path", { d: "M7 4.8h2.5a1.5 1.5 0 0 1 1.5 1.5V9" }));
            g.appendChild(svgEl("path", { d: "M9 11.2H6.5A1.5 1.5 0 0 1 5 9.7V7" }));
        }
        return g;
    }

    /* ── 节点拖拽与点击交互 ─────────────────────────────────── */
    function bindNodeInteractions(nodeG, svc) {
        nodeG.addEventListener("mouseenter", function () {
            if (!state.selection) highlightNode(svc);
        });
        nodeG.addEventListener("mouseleave", function () {
            if (!state.selection) clearHighlights();
        });

        nodeG.addEventListener("pointerdown", function (ev) {
            if (ev.button !== 0 || !state.graph) return;
            ev.stopPropagation();

            var startClientX = ev.clientX;
            var startClientY = ev.clientY;
            var origin = { x: state.graph.positions[svc].x, y: state.graph.positions[svc].y };
            var moved = false;

            nodeG.setPointerCapture(ev.pointerId);

            function onMove(moveEv) {
                var dx = moveEv.clientX - startClientX;
                var dy = moveEv.clientY - startClientY;
                if (!moved && Math.hypot(dx, dy) > 4) {
                    moved = true;
                    nodeG.classList.add("is-dragging");
                }
                if (!moved || !state.graph) return;

                var nx = origin.x + dx / state.viewport.scale;
                var ny = origin.y + dy / state.viewport.scale;
                state.graph.positions[svc] = { x: nx, y: ny };
                state.customPositions[svc] = { x: nx, y: ny };
                nodeG.setAttribute("transform", "translate(" + (nx - NODE_W / 2).toFixed(1) + "," + (ny - NODE_H / 2).toFixed(1) + ")");
                updateConnectedEdges(svc);
            }

            function onUp(upEv) {
                nodeG.releasePointerCapture(upEv.pointerId);
                nodeG.classList.remove("is-dragging");
                nodeG.removeEventListener("pointermove", onMove);
                nodeG.removeEventListener("pointerup", onUp);
                nodeG.removeEventListener("pointercancel", onUp);
                if (!moved) {
                    selectNode(svc);
                }
            }

            nodeG.addEventListener("pointermove", onMove);
            nodeG.addEventListener("pointerup", onUp);
            nodeG.addEventListener("pointercancel", onUp);
        });
    }

    function updateConnectedEdges(svc) {
        if (!state.graph) return;
        var graph = state.graph;
        var related = (graph.incoming[svc] || []).concat(graph.outgoing[svc] || []);
        related.forEach(function (link) {
            var id = edgeId(link.source, link.target);
            var ref = graph.edgeElements[id];
            if (!ref) return;
            var geom = computeEdgeGeometry(link, graph);
            ref.hitPath.setAttribute("d", geom.path);
            ref.mainPath.setAttribute("d", geom.path);
            ref.flowPath.setAttribute("d", geom.path);
            ref.pillG.setAttribute(
                "transform",
                "translate(" + (geom.midX - ref.pillW / 2).toFixed(1) + "," + (geom.midY - ref.pillH / 2).toFixed(1) + ")"
            );
        });
    }

    /* ── 画布平移与缩放 ─────────────────────────────────────── */
    function bindCanvasPanAndZoom(svg) {
        var panning = false;
        var moved = false;
        var startX = 0;
        var startY = 0;
        var originX = 0;
        var originY = 0;

        svg.addEventListener("pointerdown", function (ev) {
            if (ev.button !== 0) return;
            panning = true;
            moved = false;
            startX = ev.clientX;
            startY = ev.clientY;
            originX = state.viewport.x;
            originY = state.viewport.y;
            dom.canvas.classList.add("is-panning");
            svg.setPointerCapture(ev.pointerId);
        });

        svg.addEventListener("pointermove", function (ev) {
            if (!panning) return;
            var dx = ev.clientX - startX;
            var dy = ev.clientY - startY;
            if (!moved && Math.hypot(dx, dy) > 4) moved = true;
            state.viewport.x = originX + dx;
            state.viewport.y = originY + dy;
            applyViewportTransform();
        });

        function endPan(ev) {
            if (!panning) return;
            panning = false;
            dom.canvas.classList.remove("is-panning");
            try { svg.releasePointerCapture(ev.pointerId); } catch (e) {}
            if (!moved && state.selection) {
                closeInspector();
            }
        }

        svg.addEventListener("pointerup", endPan);
        svg.addEventListener("pointercancel", endPan);

        svg.addEventListener("wheel", function (ev) {
            ev.preventDefault();
            var rect = dom.canvas.getBoundingClientRect();
            var pointerX = ev.clientX - rect.left;
            var pointerY = ev.clientY - rect.top;
            var factor = ev.deltaY < 0 ? 1.12 : 0.89;
            zoomAt(pointerX, pointerY, state.viewport.scale * factor);
        }, { passive: false });
    }

    function zoomAt(anchorX, anchorY, nextScale) {
        var clamped = clamp(nextScale, MIN_SCALE, MAX_SCALE);
        var ratio = clamped / state.viewport.scale;
        state.viewport.x = anchorX - (anchorX - state.viewport.x) * ratio;
        state.viewport.y = anchorY - (anchorY - state.viewport.y) * ratio;
        state.viewport.scale = clamped;
        applyViewportTransform();
    }

    function applyViewportTransform() {
        if (state.graph && state.graph.viewportGroup) {
            var v = state.viewport;
            state.graph.viewportGroup.setAttribute(
                "transform",
                "translate(" + v.x.toFixed(1) + "," + v.y.toFixed(1) + ") scale(" + v.scale.toFixed(3) + ")"
            );
        }
        dom.zoomLevel.textContent = Math.round(state.viewport.scale * 100) + "%";
    }

    function fitToView(targetServices) {
        if (!state.graph || !state.graph.services.length) return;
        var rect = dom.canvas.getBoundingClientRect();
        var canvasW = rect.width || 960;
        var canvasH = rect.height || 580;
        var inspectorReserve = !dom.inspector.hidden && canvasW > 720 ? 344 : 0;
        var availW = Math.max(260, canvasW - inspectorReserve);

        var list = (targetServices && targetServices.length) ? targetServices : state.graph.services;
        var minX = Infinity, maxX = -Infinity, minY = Infinity, maxY = -Infinity;
        list.forEach(function (svc) {
            var p = state.graph.positions[svc];
            if (!p) return;
            minX = Math.min(minX, p.x - NODE_W / 2 - 24);
            maxX = Math.max(maxX, p.x + NODE_W / 2 + 24);
            minY = Math.min(minY, p.y - NODE_H / 2 - 36);
            maxY = Math.max(maxY, p.y + NODE_H / 2 + 36);
        });

        var graphW = Math.max(220, maxX - minX);
        var graphH = Math.max(160, maxY - minY);
        var padX = 56;
        var padY = 66;
        var scale = clamp(Math.min((availW - padX * 2) / graphW, (canvasH - padY * 2) / graphH), 0.45, 1.15);

        state.viewport.scale = scale;
        state.viewport.x = (availW - graphW * scale) / 2 - minX * scale;
        state.viewport.y = (canvasH - graphH * scale) / 2 - minY * scale;
        applyViewportTransform();
    }

    /* ── 高亮、选中与右侧检视抽屉 ───────────────────────────── */
    function clearHighlights() {
        if (!state.graph) return;
        Object.keys(state.graph.nodeElements).forEach(function (k) {
            state.graph.nodeElements[k].classList.remove("hl", "dim", "selected");
        });
        Object.keys(state.graph.edgeElements).forEach(function (k) {
            state.graph.edgeElements[k].group.classList.remove("hl", "dim", "selected");
        });
        Object.keys(state.graph.rowElements).forEach(function (k) {
            state.graph.rowElements[k].classList.remove("active");
        });
    }

    function highlightNode(svc) {
        if (!state.graph) return;
        clearHighlights();
        var relatedNodes = {};
        relatedNodes[svc] = true;

        state.graph.links.forEach(function (l) {
            var id = edgeId(l.source, l.target);
            var g = state.graph.edgeElements[id].group;
            if (l.source === svc || l.target === svc) {
                relatedNodes[l.source] = true;
                relatedNodes[l.target] = true;
                g.classList.add("hl");
            } else {
                g.classList.add("dim");
            }
        });

        state.graph.services.forEach(function (s) {
            var el = state.graph.nodeElements[s];
            if (s === svc) el.classList.add("hl");
            else if (relatedNodes[s]) el.classList.add("hl");
            else el.classList.add("dim");
        });
    }

    function highlightEdge(id) {
        if (!state.graph || !state.graph.edgeElements[id]) return;
        clearHighlights();
        var link = state.graph.edgeElements[id].link;

        Object.keys(state.graph.edgeElements).forEach(function (k) {
            var g = state.graph.edgeElements[k].group;
            g.classList.add(k === id ? "hl" : "dim");
        });
        state.graph.services.forEach(function (s) {
            var el = state.graph.nodeElements[s];
            el.classList.add(s === link.source || s === link.target ? "hl" : "dim");
        });
    }

    function applySelectionVisuals() {
        if (!state.graph || !state.selection) {
            clearHighlights();
            return;
        }
        if (state.selection.type === "node") {
            highlightNode(state.selection.id);
            if (state.graph.nodeElements[state.selection.id]) {
                state.graph.nodeElements[state.selection.id].classList.add("selected");
            }
        } else if (state.selection.type === "edge") {
            highlightEdge(state.selection.id);
            if (state.graph.edgeElements[state.selection.id]) {
                state.graph.edgeElements[state.selection.id].group.classList.add("selected");
            }
            if (state.graph.rowElements[state.selection.id]) {
                state.graph.rowElements[state.selection.id].classList.add("active");
            }
        }
    }

    function selectNode(svc) {
        state.selection = { type: "node", id: svc };
        applySelectionVisuals();
        renderInspector();
    }

    function selectEdge(id) {
        state.selection = { type: "edge", id: id };
        applySelectionVisuals();
        renderInspector();
    }

    function closeInspector() {
        state.selection = null;
        dom.inspector.hidden = true;
        dom.stage.classList.remove("inspector-open");
        clearHighlights();
    }

    function renderInspector() {
        if (!state.graph || !state.selection) {
            closeInspector();
            return;
        }
        dom.inspector.hidden = false;
        dom.stage.classList.add("inspector-open");

        if (state.selection.type === "node") {
            renderNodeInspector(state.selection.id);
        } else {
            renderEdgeInspector(state.selection.id);
        }
    }

    function renderNodeInspector(svc) {
        var graph = state.graph;
        var st = graph.stats[svc];
        var roleInfo = getPalette().roles[graph.roles[svc]];
        var okPct = Math.max(0, Math.min(100, (1 - st.errorRate) * 100));
        var upstream = graph.incoming[svc] || [];
        var downstream = graph.outgoing[svc] || [];

        dom.inspectorBadge.textContent = roleInfo.label + "服务";
        dom.inspectorBadge.classList.toggle("is-err", st.errorCount > 0);
        dom.inspectorTitle.textContent = svc;

        var html =
            '<div class="inspector-kpis">' +
                '<div class="inspector-kpi"><div class="inspector-kpi-label">关联总调用</div><div class="inspector-kpi-value mono">' + escapeHtml(formatCount(st.totalCalls)) + '</div></div>' +
                '<div class="inspector-kpi"><div class="inspector-kpi-label">平均耗时</div><div class="inspector-kpi-value mono">' + escapeHtml(formatLatency(st.avgLatency)) + '</div></div>' +
                '<div class="inspector-kpi"><div class="inspector-kpi-label">入站 / 出站</div><div class="inspector-kpi-value mono">' + escapeHtml(formatCount(st.inCalls) + " / " + formatCount(st.outCalls)) + '</div></div>' +
                '<div class="inspector-kpi"><div class="inspector-kpi-label">异常率</div><div class="inspector-kpi-value mono ' + (st.errorCount > 0 ? "is-err" : "is-ok") + '">' + escapeHtml((st.errorRate * 100).toFixed(1) + "%") + '</div></div>' +
            '</div>' +
            '<div>' +
                '<div class="inspector-section-title"><span>健康度</span><span class="mono">' + okPct.toFixed(1) + '%</span></div>' +
                '<div class="inspector-health-bar"><div class="inspector-health-fill" style="width:' + okPct.toFixed(1) + '%"></div></div>' +
            '</div>' +
            buildRelationSection("上游调用方", upstream, "source") +
            buildRelationSection("下游被调方", downstream, "target") +
            '<div class="inspector-actions">' +
                '<button class="secondary-button" type="button" data-action="focus-node" data-svc="' + escapeHtml(svc) + '">聚焦邻接视图</button>' +
                '<button class="secondary-button" type="button" data-action="filter-node" data-svc="' + escapeHtml(shortName(svc)) + '">仅看此服务</button>' +
            '</div>';

        dom.inspectorBody.innerHTML = html;
        bindInspectorActions();
    }

    function renderEdgeInspector(id) {
        var ref = state.graph.edgeElements[id];
        if (!ref) return;
        var l = ref.link;
        var errRate = l.callCount > 0 ? (l.errorCount / l.callCount) * 100 : 0;
        var okPct = Math.max(0, 100 - errRate);

        dom.inspectorBadge.textContent = l.errorCount > 0 ? "异常依赖边" : "正常依赖边";
        dom.inspectorBadge.classList.toggle("is-err", l.errorCount > 0);
        dom.inspectorTitle.textContent = shortName(l.source) + " → " + shortName(l.target);

        var html =
            '<div class="inspector-kpis">' +
                '<div class="inspector-kpi"><div class="inspector-kpi-label">调用次数</div><div class="inspector-kpi-value mono">' + escapeHtml(String(l.callCount)) + '</div></div>' +
                '<div class="inspector-kpi"><div class="inspector-kpi-label">异常次数</div><div class="inspector-kpi-value mono ' + (l.errorCount > 0 ? "is-err" : "is-ok") + '">' + escapeHtml(String(l.errorCount)) + '</div></div>' +
                '<div class="inspector-kpi"><div class="inspector-kpi-label">异常率</div><div class="inspector-kpi-value mono ' + (l.errorCount > 0 ? "is-err" : "is-ok") + '">' + escapeHtml(errRate.toFixed(1) + "%") + '</div></div>' +
                '<div class="inspector-kpi"><div class="inspector-kpi-label">平均耗时</div><div class="inspector-kpi-value mono">' + escapeHtml(formatLatency(l.avgDurationMillis)) + '</div></div>' +
            '</div>' +
            '<div>' +
                '<div class="inspector-section-title"><span>链路成功率</span><span class="mono">' + okPct.toFixed(1) + '%</span></div>' +
                '<div class="inspector-health-bar"><div class="inspector-health-fill" style="width:' + okPct.toFixed(1) + '%"></div></div>' +
            '</div>' +
            '<div>' +
                '<div class="inspector-section-title"><span>两端服务节点</span></div>' +
                '<div class="inspector-rel-list">' +
                    '<button class="inspector-rel-item" type="button" data-jump-node="' + escapeHtml(l.source) + '">' +
                        '<span class="inspector-rel-name">调用方 · ' + escapeHtml(l.source) + '</span>' +
                        '<span class="inspector-rel-meta">查看 →</span>' +
                    '</button>' +
                    '<button class="inspector-rel-item" type="button" data-jump-node="' + escapeHtml(l.target) + '">' +
                        '<span class="inspector-rel-name">被调方 · ' + escapeHtml(l.target) + '</span>' +
                        '<span class="inspector-rel-meta">查看 →</span>' +
                    '</button>' +
                '</div>' +
            '</div>';

        dom.inspectorBody.innerHTML = html;
        bindInspectorActions();
    }

    function buildRelationSection(title, list, peerField) {
        var body;
        if (!list.length) {
            body = '<div class="inspector-empty">无' + escapeHtml(title) + '</div>';
        } else {
            body = '<div class="inspector-rel-list">' + list.map(function (l) {
                var peer = l[peerField];
                var meta = formatCount(l.callCount) + "次 · " + formatLatency(l.avgDurationMillis) +
                    (l.errorCount > 0 ? ' · <span class="is-err">' + l.errorCount + "错</span>" : "");
                return '<button class="inspector-rel-item" type="button" data-jump-node="' + escapeHtml(peer) + '" title="' + escapeHtml(peer) + '">' +
                    '<span class="inspector-rel-name">' + escapeHtml(shortName(peer)) + '</span>' +
                    '<span class="inspector-rel-meta">' + meta + '</span>' +
                '</button>';
            }).join("") + '</div>';
        }
        return '<div><div class="inspector-section-title"><span>' + escapeHtml(title) + '</span><span>' + list.length + '</span></div>' + body + '</div>';
    }

    function bindInspectorActions() {
        dom.inspectorBody.querySelectorAll("[data-jump-node]").forEach(function (btn) {
            btn.addEventListener("click", function () {
                selectNode(btn.getAttribute("data-jump-node"));
            });
        });
        var focusBtn = dom.inspectorBody.querySelector('[data-action="focus-node"]');
        if (focusBtn) {
            focusBtn.addEventListener("click", function () {
                var svc = focusBtn.getAttribute("data-svc");
                if (!state.graph) return;
                var set = [svc];
                (state.graph.incoming[svc] || []).forEach(function (l) { set.push(l.source); });
                (state.graph.outgoing[svc] || []).forEach(function (l) { set.push(l.target); });
                fitToView(set);
            });
        }
        var filterBtn = dom.inspectorBody.querySelector('[data-action="filter-node"]');
        if (filterBtn) {
            filterBtn.addEventListener("click", function () {
                var name = filterBtn.getAttribute("data-svc");
                dom.filterInput.value = name;
                state.query = name.toLowerCase();
                applyFilters(true);
            });
        }
    }

    /* ── 底部明细表（双向联动） ─────────────────────────────── */
    function createTableRow(link, graph, maxLatency) {
        var id = edgeId(link.source, link.target);
        var rate = link.callCount > 0 ? (link.errorCount / link.callCount) * 100 : 0;
        var latPct = clamp((link.avgDurationMillis / maxLatency) * 100, 6, 100);
        var latClass = link.avgDurationMillis >= VERY_SLOW_LATENCY_MS
            ? "very-slow"
            : (link.avgDurationMillis >= SLOW_LATENCY_MS ? "slow" : "");

        var tr = document.createElement("tr");
        tr.className = "topo-table-row";
        tr.innerHTML =
            '<td><span class="svc-pill" data-role="' + escapeHtml(graph.roles[link.source]) + '"></span><span class="mono" title="' + escapeHtml(link.source) + '">' + escapeHtml(shortName(link.source)) + '</span></td>' +
            '<td><span class="svc-pill" data-role="' + escapeHtml(graph.roles[link.target]) + '"></span><span class="mono" title="' + escapeHtml(link.target) + '">' + escapeHtml(shortName(link.target)) + '</span></td>' +
            '<td class="mono">' + escapeHtml(String(link.callCount)) + '</td>' +
            '<td class="mono ' + (link.errorCount > 0 ? "err-count" : "") + '">' + escapeHtml(String(link.errorCount)) + '</td>' +
            '<td><span class="rate-badge ' + (link.errorCount > 0 ? "err" : "ok") + '">' + escapeHtml(rate.toFixed(1) + "%") + '</span></td>' +
            '<td><div class="latency-cell"><span class="mono">' + escapeHtml(formatLatency(link.avgDurationMillis)) + '</span><span class="latency-bar-track"><span class="latency-bar-fill ' + latClass + '" style="width:' + latPct.toFixed(0) + '%"></span></span></div></td>';

        tr.addEventListener("mouseenter", function () {
            if (!state.selection) highlightEdge(id);
        });
        tr.addEventListener("mouseleave", function () {
            if (!state.selection) clearHighlights();
        });
        tr.addEventListener("click", function () {
            selectEdge(id);
            fitToView([link.source, link.target]);
        });
        return tr;
    }

    /* ── 筛选与异步数据加载（带竞态防护） ───────────────────── */
    function applyFilters(shouldFit) {
        var q = state.query;
        state.filteredLinks = state.allLinks.filter(function (l) {
            if (state.errorOnly && l.errorCount <= 0) return false;
            if (!q) return true;
            return l.source.toLowerCase().indexOf(q) !== -1 || l.target.toLowerCase().indexOf(q) !== -1;
        });
        renderTopology(shouldFit);
    }

    function loadTopology() {
        if (state.abortController) {
            try { state.abortController.abort(); } catch (e) {}
        }
        var controller = typeof AbortController !== "undefined" ? new AbortController() : null;
        state.abortController = controller;
        var seq = ++state.requestSeq;

        setOverlayState("loading");
        dom.topoLabel.textContent = "正在加载拓扑数据…";

        var params = ["limit=500"];
        if (state.minutes > 0) {
            var now = Date.now();
            params.push("fromMillis=" + (now - state.minutes * 60 * 1000));
            params.push("toMillis=" + now);
        }

        fetch("/api/trace/topology?" + params.join("&"), {
            headers: { "Accept": "application/json" },
            signal: controller ? controller.signal : undefined
        }).then(function (r) {
            if (!r.ok) throw new Error("HTTP " + r.status);
            return r.json();
        }).then(function (links) {
            if (seq !== state.requestSeq) return;
            state.allLinks = Array.isArray(links) ? links : [];
            applyFilters(true);
        }).catch(function (err) {
            if (err && err.name === "AbortError") return;
            if (seq !== state.requestSeq) return;
            setOverlayState("error", "加载拓扑失败：" + err.message);
            showToast("加载拓扑失败：" + err.message, true);
        });
    }

    /* ── 全局控件事件绑定 ───────────────────────────────────── */
    var searchTimer = null;
    dom.filterInput.addEventListener("input", function () {
        clearTimeout(searchTimer);
        searchTimer = setTimeout(function () {
            state.query = dom.filterInput.value.trim().toLowerCase();
            applyFilters(true);
        }, 150);
    });

    dom.errorToggle.addEventListener("click", function () {
        state.errorOnly = !state.errorOnly;
        dom.errorToggle.classList.toggle("active", state.errorOnly);
        dom.errorToggle.setAttribute("aria-pressed", String(state.errorOnly));
        applyFilters(true);
    });

    document.querySelectorAll(".topo-range-btn").forEach(function (btn) {
        btn.addEventListener("click", function () {
            document.querySelectorAll(".topo-range-btn").forEach(function (b) { b.classList.remove("active"); });
            btn.classList.add("active");
            state.minutes = parseInt(btn.dataset.minutes, 10) || 0;
            loadTopology();
        });
    });

    document.querySelectorAll(".topo-seg-btn").forEach(function (btn) {
        btn.addEventListener("click", function () {
            var nextMode = btn.dataset.layout;
            if (nextMode === state.layoutMode) return;
            document.querySelectorAll(".topo-seg-btn").forEach(function (b) { b.classList.remove("active"); });
            btn.classList.add("active");
            state.layoutMode = nextMode;
            state.customPositions = {};
            renderTopology(true);
        });
    });

    dom.zoomIn.addEventListener("click", function () {
        var rect = dom.canvas.getBoundingClientRect();
        zoomAt(rect.width / 2, rect.height / 2, state.viewport.scale * 1.18);
    });

    dom.zoomOut.addEventListener("click", function () {
        var rect = dom.canvas.getBoundingClientRect();
        zoomAt(rect.width / 2, rect.height / 2, state.viewport.scale * 0.84);
    });

    dom.zoomFit.addEventListener("click", function () {
        fitToView();
    });

    dom.zoomReset.addEventListener("click", function () {
        state.customPositions = {};
        renderTopology(true);
        showToast("已恢复默认拓扑布局");
    });

    dom.inspectorClose.addEventListener("click", closeInspector);
    dom.refreshBtn.addEventListener("click", loadTopology);
    dom.retryBtn.addEventListener("click", loadTopology);
    dom.emptyReset.addEventListener("click", function () {
        dom.filterInput.value = "";
        state.query = "";
        state.errorOnly = false;
        dom.errorToggle.classList.remove("active");
        dom.errorToggle.setAttribute("aria-pressed", "false");
        applyFilters(true);
    });

    window.addEventListener("keydown", function (ev) {
        if (ev.key === "Escape" && state.selection) {
            closeInspector();
        }
    });

    var resizeTimer = null;
    window.addEventListener("resize", function () {
        clearTimeout(resizeTimer);
        resizeTimer = setTimeout(function () {
            if (state.graph) fitToView();
        }, 180);
    });

    window.addEventListener("infra-trace-theme-change", function () {
        if (state.graph && state.filteredLinks.length) {
            renderTopology(false);
        }
    });

    loadTopology();
})();
