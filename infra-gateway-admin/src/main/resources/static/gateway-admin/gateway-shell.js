(function () {
    "use strict";

    var THEME_KEY = "infra-gateway-theme";
    var API_ROOT = "/api/gateway";
    var VALID_THEMES = { porcelain: true, bento: true };

    var VIEW_PATHS = {
        overview: "/",
        routes: "/routes",
        upstreams: "/services",
        traffic: "/traffic",
        plugins: "/plugins",
        security: "/security",
        logs: "/logs",
        debugger: "/debugger"
    };

    var Icons = {
        overview: '<svg width="15" height="15" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2"><rect x="3" y="3" width="7" height="9" rx="2"/><rect x="14" y="3" width="7" height="5" rx="2"/><rect x="14" y="12" width="7" height="9" rx="2"/><rect x="3" y="16" width="7" height="5" rx="2"/></svg>',
        routes: '<svg width="15" height="15" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2"><circle cx="6" cy="19" r="3"/><path d="M9 19h8.5a3.5 3.5 0 0 0 0-7h-11a3.5 3.5 0 0 1 0-7H15"/><circle cx="18" cy="5" r="3"/></svg>',
        upstreams: '<svg width="15" height="15" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2"><rect x="2" y="3" width="20" height="7" rx="2"/><rect x="2" y="14" width="20" height="7" rx="2"/><circle cx="6.5" cy="6.5" r="1" fill="currentColor"/><circle cx="6.5" cy="17.5" r="1" fill="currentColor"/></svg>',
        traffic: '<svg width="15" height="15" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2"><path d="M16 3h5v5"/><path d="M8 3H3v5"/><path d="M12 22v-8.3a4 4 0 0 0-1.172-2.872L3 3"/><path d="m15 9 6-6"/></svg>',
        plugins: '<svg width="15" height="15" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2"><path d="M12 2l3.09 6.26L22 9.27l-5 4.87 1.18 6.88L12 17.77l-6.18 3.25L7 14.14 2 9.27l6.91-1.01L12 2z"/></svg>',
        security: '<svg width="15" height="15" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2"><path d="M12 22s8-4 8-10V5l-8-3-8 3v7c0 6 8 10 8 10z"/></svg>',
        logs: '<svg width="15" height="15" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2"><polyline points="4 17 10 11 4 5"/><line x1="12" y1="19" x2="20" y2="19"/></svg>',
        debugger: '<svg width="15" height="15" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2"><polygon points="5 3 19 12 5 21 5 3"/></svg>',
        plus: '<svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.2"><line x1="12" y1="5" x2="12" y2="19"/><line x1="5" y1="12" x2="19" y2="12"/></svg>',
        arrow: '<svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2"><path d="M5 12h14"/><path d="m12 5 7 7-7 7"/></svg>',
        edit: '<svg width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2"><path d="M11 4H4a2 2 0 0 0-2 2v14a2 2 0 0 0 2 2h14a2 2 0 0 0 2-2v-7"/><path d="M18.5 2.5a2.121 2.121 0 0 1 3 3L12 15l-4 1 1-4 9.5-9.5z"/></svg>',
        trash: '<svg width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2"><polyline points="3 6 5 6 21 6"/><path d="M19 6v14a2 2 0 0 1-2 2H7a2 2 0 0 1-2-2V6m3 0V4a2 2 0 0 1 2-2h4a2 2 0 0 1 2 2v2"/></svg>',
        copy: '<svg width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2"><rect x="9" y="9" width="13" height="13" rx="2"/><path d="M5 15H4a2 2 0 0 1-2-2V4a2 2 0 0 1 2-2h9a2 2 0 0 1 2 2v1"/></svg>',
        refresh: '<svg width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2"><path d="M3 12a9 9 0 0 1 9-9 9.75 9.75 0 0 1 6.74 2.74L21 8"/><path d="M21 3v5h-5"/><path d="M21 12a9 9 0 0 1-9 9 9.75 9.75 0 0 1-6.74-2.74L3 16"/><path d="M8 16H3v5"/></svg>'
    };

    var NAV_ITEMS = [
        { id: "overview", label: "监控总览", shortLabel: "总览" },
        { id: "routes", label: "路由管理", shortLabel: "路由" },
        { id: "upstreams", label: "上游与节点", shortLabel: "上游节点" },
        { id: "traffic", label: "灰度与流量", shortLabel: "灰度拓扑" },
        { id: "plugins", label: "插件市场", shortLabel: "插件市场" },
        { id: "security", label: "安全与证书", shortLabel: "安全证书" },
        { id: "logs", label: "访问日志", shortLabel: "日志追踪" },
        { id: "debugger", label: "沙箱与发布", shortLabel: "沙箱发布" }
    ];

    var Utils = {
        esc: function (value) {
            return String(value === null || value === undefined ? "" : value)
                .replace(/&/g, "&amp;")
                .replace(/</g, "&lt;")
                .replace(/>/g, "&gt;")
                .replace(/"/g, "&quot;")
                .replace(/'/g, "&#39;");
        },
        escAttr: function (value) {
            return this.esc(value).replace(/`/g, "&#96;");
        },
        fmtNum: function (num) {
            var n = Number(num || 0);
            if (n >= 1000000) return (n / 1000000).toFixed(2) + "M";
            if (n >= 1000) return (n / 1000).toFixed(1) + "k";
            return String(n);
        },
        fmtTime: function (ts) {
            if (!ts) return "-";
            var d = new Date(Number(ts));
            if (isNaN(d.getTime())) return "-";
            var pad = function (v) { return v < 10 ? "0" + v : String(v); };
            return d.getFullYear() + "-" + pad(d.getMonth() + 1) + "-" + pad(d.getDate()) + " " +
                pad(d.getHours()) + ":" + pad(d.getMinutes()) + ":" + pad(d.getSeconds());
        },
        methodBadge: function (m) {
            var upper = String(m || "ANY").toUpperCase();
            var clsMap = {
                GET: "gw-pill-sky",
                POST: "gw-pill-emerald",
                PUT: "gw-pill-amber",
                DELETE: "gw-pill-rose",
                PATCH: "gw-pill-violet"
            };
            return '<span class="gw-pill mono ' + (clsMap[upper] || "gw-pill-slate") + '">' + this.esc(upper) + "</span>";
        },
        statusBadge: function (code) {
            var c = Number(code || 200);
            var cls = c >= 500 ? "gw-pill-rose" : (c >= 400 ? "gw-pill-amber" : "gw-pill-emerald");
            return '<span class="gw-pill mono ' + cls + '">' + this.esc(c) + "</span>";
        },
        sparklineSvg: function (values, stroke, fillId, h, w) {
            var list = Array.isArray(values) && values.length >= 2 ? values : [0, 0, 0, 0];
            var width = w || 112;
            var height = h || 34;
            var min = Math.min.apply(null, list);
            var max = Math.max.apply(null, list);
            var span = Math.max(1, max - min);
            var pts = list.map(function (v, idx) {
                return [
                    (idx / (list.length - 1)) * width,
                    height - 4 - ((v - min) / span) * (height - 8)
                ];
            });
            var line = "M " + pts[0][0].toFixed(1) + " " + pts[0][1].toFixed(1);
            for (var i = 1; i < pts.length; i++) {
                var cx = ((pts[i - 1][0] + pts[i][0]) / 2).toFixed(1);
                line += " C " + cx + " " + pts[i - 1][1].toFixed(1) + ", " + cx + " " + pts[i][1].toFixed(1) + ", " + pts[i][0].toFixed(1) + " " + pts[i][1].toFixed(1);
            }
            var area = line + " L " + width + " " + height + " L 0 " + height + " Z";
            var last = pts[pts.length - 1];
            return '<svg viewBox="0 0 ' + width + " " + height + '" width="' + width + '" height="' + height + '" style="overflow:visible;flex-shrink:0" aria-hidden="true">' +
                '<defs><linearGradient id="' + fillId + '" x1="0" y1="0" x2="0" y2="1">' +
                '<stop offset="0%" stop-color="' + stroke + '" stop-opacity="0.28"/>' +
                '<stop offset="100%" stop-color="' + stroke + '" stop-opacity="0"/>' +
                "</linearGradient></defs>" +
                '<path d="' + area + '" fill="url(#' + fillId + ')"/>' +
                '<path d="' + line + '" fill="none" stroke="' + stroke + '" stroke-width="2.2" stroke-linecap="round"/>' +
                '<circle cx="' + last[0].toFixed(1) + '" cy="' + last[1].toFixed(1) + '" r="3.2" fill="#ffffff" stroke="' + stroke + '" stroke-width="2"/>' +
                "</svg>";
        },
        copyText: function (text) {
            if (navigator.clipboard && navigator.clipboard.writeText) {
                return navigator.clipboard.writeText(text).then(function () { return true; }).catch(function () { return false; });
            }
            var ta = document.createElement("textarea");
            ta.value = text;
            ta.style.position = "fixed";
            ta.style.opacity = "0";
            document.body.appendChild(ta);
            ta.select();
            var ok = false;
            try { ok = document.execCommand("copy"); } catch (e) {}
            ta.remove();
            return Promise.resolve(ok);
        }
    };

    var Api = {
        controllers: {},
        request: function (path, options) {
            var opts = options || {};
            var method = (opts.method || "GET").toUpperCase();
            var signal = opts.signal;
            if (opts.abortKey) {
                if (this.controllers[opts.abortKey]) {
                    this.controllers[opts.abortKey].abort();
                }
                var ctrl = new AbortController();
                this.controllers[opts.abortKey] = ctrl;
                signal = ctrl.signal;
            }
            var headers = Object.assign({ "Content-Type": "application/json" }, opts.headers || {});
            var csrfToken = document.querySelector('meta[name="_csrf"]') ? document.querySelector('meta[name="_csrf"]').content : "";
            var csrfHeader = document.querySelector('meta[name="_csrf_header"]') ? document.querySelector('meta[name="_csrf_header"]').content : "";
            if (csrfToken && csrfHeader && ["GET", "HEAD", "OPTIONS"].indexOf(method) === -1) {
                headers[csrfHeader] = csrfToken;
            }
            var fetchOpts = { method: method, headers: headers, signal: signal };
            if (opts.body !== undefined) {
                fetchOpts.body = JSON.stringify(opts.body);
            }
            return fetch(API_ROOT + path, fetchOpts).then(function (resp) {
                if (resp.status === 204) {
                    return null;
                }
                return resp.json().catch(function () { return {}; }).then(function (payload) {
                    if (!resp.ok) {
                        var err = new Error((payload && payload.message) ? payload.message : ("HTTP " + resp.status));
                        err.status = resp.status;
                        throw err;
                    }
                    return payload;
                });
            });
        }
    };

    var Theme = {
        get: function () {
            var attr = document.documentElement.getAttribute("data-theme");
            return VALID_THEMES[attr] ? attr : "porcelain";
        },
        set: function (theme, emit) {
            var next = VALID_THEMES[theme] ? theme : "porcelain";
            document.documentElement.setAttribute("data-theme", next);
            try { window.localStorage.setItem(THEME_KEY, next); } catch (e) {}
            this.syncUi(next);
            if (emit !== false) {
                window.dispatchEvent(new CustomEvent("infra-gateway-theme-change", { detail: { theme: next } }));
            }
        },
        syncUi: function (theme) {
            document.querySelectorAll("[data-theme-choice]").forEach(function (btn) {
                var active = btn.getAttribute("data-theme-choice") === theme;
                btn.classList.toggle("active", active);
                btn.setAttribute("aria-pressed", String(active));
            });
            var badge = document.getElementById("gw-theme-badge");
            var sub = document.getElementById("gw-brand-sub");
            var urlEl = document.getElementById("gw-dataplane-url");
            if (badge) {
                badge.textContent = theme === "bento" ? "Apple Bento Glass" : "Porcelain Cloud";
            }
            if (sub) {
                sub.textContent = theme === "bento" ? "Apple Bento Glass" : "云原生网关控制平面";
            }
            if (urlEl && State.gatewayBaseUrl) {
                urlEl.textContent = theme === "bento"
                    ? State.gatewayBaseUrl.replace(/^https?:\/\//i, "")
                    : State.gatewayBaseUrl;
            }
        }
    };

    var State = {
        view: "overview",
        gatewayBaseUrl: "",
        gatewayOnline: false,
        revision: 0,
        pendingChanges: [],
        routes: [],
        services: [],
        plugins: [],
        certs: [],
        trafficPolicies: []
    };

    var ViewsRegistry = {};

    var Shell = {
        timers: [],
        cleanups: [],
        renderSeq: 0,
        registerView: function (id, viewImpl) {
            ViewsRegistry[id] = viewImpl;
        },
        clearLifecycle: function () {
            this.timers.forEach(function (t) { clearInterval(t); });
            this.timers = [];
            this.cleanups.forEach(function (fn) {
                try { fn(); } catch (e) {}
            });
            this.cleanups = [];
        },
        every: function (fn, ms) {
            this.timers.push(setInterval(fn, ms));
        },
        onCleanup: function (fn) {
            this.cleanups.push(fn);
        },
        init: function () {
            State.gatewayBaseUrl = document.body.dataset.gatewayUrl || "http://127.0.0.1:19080";
            Theme.syncUi(Theme.get());
            this.bindGlobalEvents();
            this.renderNav();
            this.refreshMeta();
            var initial = document.body.dataset.initialView || "overview";
            this.navigate(ViewsRegistry[initial] ? initial : "overview", null, true);
        },
        bindGlobalEvents: function () {
            var self = this;
            document.querySelectorAll("[data-theme-choice]").forEach(function (btn) {
                btn.addEventListener("click", function () {
                    var target = btn.getAttribute("data-theme-choice");
                    if (target !== Theme.get()) {
                        Theme.set(target, true);
                        self.toast(target === "bento" ? "已切换至 Apple Bento 轻玻璃主题" : "已切换至 Cloudflare / Stripe 瓷白主题", "ok");
                    }
                });
            });

            window.addEventListener("infra-gateway-theme-change", function () {
                self.navigate(State.view, null, true);
            });

            window.addEventListener("storage", function (ev) {
                if (ev.key === THEME_KEY && ev.newValue && VALID_THEMES[ev.newValue]) {
                    Theme.set(ev.newValue, true);
                }
            });

            document.querySelectorAll("[data-nav]").forEach(function (el) {
                el.addEventListener("click", function () {
                    self.navigate(el.getAttribute("data-nav"));
                });
            });

            var searchBtn = document.getElementById("gw-quick-search-btn");
            if (searchBtn) searchBtn.addEventListener("click", function () { self.openQuickSearch(); });

            var debugBtn = document.getElementById("gw-quick-debug-btn");
            if (debugBtn) debugBtn.addEventListener("click", function () { self.navigate("debugger"); });

            var publishBtn = document.getElementById("gw-publish-btn");
            if (publishBtn) publishBtn.addEventListener("click", function () { self.openPublishModal(); });

            var drawerOverlay = document.getElementById("gw-drawer-overlay");
            var drawerClose = document.getElementById("gw-drawer-close");
            if (drawerClose) drawerClose.addEventListener("click", function () { self.closeDrawer(); });
            if (drawerOverlay) {
                drawerOverlay.addEventListener("click", function (ev) {
                    if (ev.target === drawerOverlay) self.closeDrawer();
                });
            }

            var modalOverlay = document.getElementById("gw-modal-overlay");
            var modalClose = document.getElementById("gw-modal-close");
            if (modalClose) modalClose.addEventListener("click", function () { self.closeModal(); });
            if (modalOverlay) {
                modalOverlay.addEventListener("click", function (ev) {
                    if (ev.target === modalOverlay) self.closeModal();
                });
            }

            window.addEventListener("keydown", function (ev) {
                if ((ev.metaKey || ev.ctrlKey) && ev.key.toLowerCase() === "k") {
                    ev.preventDefault();
                    self.openQuickSearch();
                } else if (ev.key === "Escape") {
                    self.closeDrawer();
                    self.closeModal();
                }
            });
        },
        renderNav: function () {
            var topHtml = NAV_ITEMS.map(function (item) {
                var activeCls = State.view === item.id ? " active" : "";
                return '<button type="button" class="gw-tab' + activeCls + '" data-nav-tab="' + item.id + '">' +
                    Icons[item.id] + "<span>" + Utils.esc(item.label) + "</span></button>";
            }).join("");

            var dockHtml = NAV_ITEMS.map(function (item) {
                var activeCls = State.view === item.id ? " active" : "";
                return '<button type="button" class="gw-tab' + activeCls + '" data-nav-tab="' + item.id + '">' +
                    "<span>" + Utils.esc(item.shortLabel || item.label) + "</span></button>";
            }).join("");

            [
                { id: "gw-top-nav", html: topHtml },
                { id: "gw-dock-nav", html: dockHtml }
            ].forEach(function (cfg) {
                var nav = document.getElementById(cfg.id);
                if (!nav) return;
                nav.innerHTML = cfg.html;
                nav.querySelectorAll("[data-nav-tab]").forEach(function (btn) {
                    btn.addEventListener("click", function () {
                        Shell.navigate(btn.getAttribute("data-nav-tab"));
                    });
                });
            });
        },
        syncHeaderBadges: function () {
            var pendingEl = document.getElementById("gw-pending-count");
            if (pendingEl) {
                var cnt = State.pendingChanges.length;
                pendingEl.textContent = String(cnt);
                pendingEl.hidden = cnt === 0;
            }
            var revEl = document.getElementById("gw-rev-pill");
            if (revEl) {
                revEl.textContent = "rev #" + State.revision;
            }
            var dot = document.getElementById("gw-live-dot");
            if (dot) {
                dot.classList.toggle("offline", !State.gatewayOnline);
            }
        },
        refreshMeta: function () {
            var self = this;
            return Promise.all([
                Api.request("/releases/pending").catch(function () { return []; }),
                Api.request("/releases?limit=1").catch(function () { return []; })
            ]).then(function (results) {
                State.pendingChanges = Array.isArray(results[0]) ? results[0] : [];
                var releases = Array.isArray(results[1]) ? results[1] : [];
                if (releases.length > 0) {
                    State.revision = releases[0].revision || 0;
                }
                self.syncHeaderBadges();
            });
        },
        navigate: function (viewId, params, skipPushState) {
            var targetId = ViewsRegistry[viewId] ? viewId : "overview";
            State.view = targetId;
            this.clearLifecycle();
            this.renderNav();
            if (!skipPushState && VIEW_PATHS[targetId] && window.location.pathname !== VIEW_PATHS[targetId]) {
                try {
                    window.history.replaceState({ view: targetId }, "", VIEW_PATHS[targetId]);
                } catch (e) {}
            }
            var main = document.getElementById("gw-app-main");
            if (!main) return;
            var view = ViewsRegistry[targetId];
            if (!view) {
                main.innerHTML = '<div class="gw-empty-box"><p class="gw-muted">模块尚未就绪</p></div>';
                return;
            }
            var seq = ++this.renderSeq;
            main.innerHTML = '<div class="gw-loading-shell"><div class="gw-spinner"></div><p class="gw-muted">正在加载模块数据...</p></div>';
            Promise.resolve(view.mount(main, params || {}, seq)).catch(function (err) {
                if (err && err.name === "AbortError") return;
                if (seq !== Shell.renderSeq) return;
                main.innerHTML = '<div class="gw-error-box">' +
                    '<strong style="color:var(--gw-rose)">模块加载失败</strong>' +
                    '<p class="gw-muted">' + Utils.esc(err ? err.message : "未知错误") + "</p>" +
                    '<button type="button" class="gw-btn" id="gw-retry-view">重新加载</button></div>';
                var retry = document.getElementById("gw-retry-view");
                if (retry) retry.addEventListener("click", function () { Shell.navigate(targetId, params, true); });
            });
        },
        openDrawer: function (cfg) {
            document.getElementById("gw-drawer-title").textContent = cfg.title || "配置面板";
            document.getElementById("gw-drawer-sub").textContent = cfg.sub || "";
            document.getElementById("gw-drawer-body").innerHTML = cfg.body || "";
            document.getElementById("gw-drawer-footer").innerHTML = cfg.footer || "";
            var overlay = document.getElementById("gw-drawer-overlay");
            overlay.classList.add("open");
            overlay.setAttribute("aria-hidden", "false");
            if (typeof cfg.onReady === "function") {
                cfg.onReady(document.getElementById("gw-drawer-body"), document.getElementById("gw-drawer-footer"));
            }
        },
        closeDrawer: function () {
            var overlay = document.getElementById("gw-drawer-overlay");
            if (!overlay) return;
            overlay.classList.remove("open");
            overlay.setAttribute("aria-hidden", "true");
        },
        openModal: function (cfg) {
            document.getElementById("gw-modal-title").textContent = cfg.title || "操作确认";
            document.getElementById("gw-modal-sub").textContent = cfg.sub || "";
            document.getElementById("gw-modal-body").innerHTML = cfg.body || "";
            document.getElementById("gw-modal-footer").innerHTML = cfg.footer || "";
            var overlay = document.getElementById("gw-modal-overlay");
            overlay.classList.add("open");
            overlay.setAttribute("aria-hidden", "false");
            if (typeof cfg.onReady === "function") {
                cfg.onReady(document.getElementById("gw-modal-body"), document.getElementById("gw-modal-footer"));
            }
        },
        closeModal: function () {
            var overlay = document.getElementById("gw-modal-overlay");
            if (!overlay) return;
            overlay.classList.remove("open");
            overlay.setAttribute("aria-hidden", "true");
        },
        confirmDanger: function (title, message, approveLabel) {
            var self = this;
            return new Promise(function (resolve) {
                self.openModal({
                    title: title || "确认操作",
                    sub: "高风险变更请谨慎确认",
                    body: '<p style="font-size:13px;color:var(--gw-ink-2);line-height:1.65">' + Utils.esc(message) + "</p>",
                    footer: '<button type="button" class="gw-btn" id="gw-cfm-cancel">取消</button>' +
                        '<button type="button" class="gw-btn gw-btn-danger" id="gw-cfm-ok">' + Utils.esc(approveLabel || "确认删除") + "</button>",
                    onReady: function (_, footer) {
                        footer.querySelector("#gw-cfm-cancel").addEventListener("click", function () {
                            self.closeModal();
                            resolve(false);
                        });
                        footer.querySelector("#gw-cfm-ok").addEventListener("click", function () {
                            self.closeModal();
                            resolve(true);
                        });
                    }
                });
            });
        },
        toast: function (message, level) {
            var stack = document.getElementById("gw-toast-stack");
            if (!stack) return;
            var el = document.createElement("div");
            el.className = "gw-toast " + (level || "ok");
            el.innerHTML = '<span class="gw-toast-dot"></span><span>' + Utils.esc(message) + "</span>";
            stack.appendChild(el);
            setTimeout(function () {
                el.style.opacity = "0";
                el.style.transition = "opacity 220ms ease";
                setTimeout(function () { el.remove(); }, 230);
            }, 3200);
        },
        openQuickSearch: function () {
            var self = this;
            this.openModal({
                title: "快速检索工作台",
                sub: "检索路由、上游服务、插件或快速跳转任意模块（Esc 关闭）",
                body: '<input id="gw-qs-input" class="gw-input" type="search" placeholder="输入关键词，例如 order、rate-limit、tls、日志..." autocomplete="off">' +
                    '<div id="gw-qs-list" class="gw-stack-sm" style="max-height:320px;overflow-y:auto"></div>',
                footer: '<button type="button" class="gw-btn" id="gw-qs-close">关闭</button>',
                onReady: function (body, footer) {
                    footer.querySelector("#gw-qs-close").addEventListener("click", function () { self.closeModal(); });
                    var input = body.querySelector("#gw-qs-input");
                    var listEl = body.querySelector("#gw-qs-list");
                    var renderMatches = function (q) {
                        var kw = (q || "").trim().toLowerCase();
                        var rows = [];
                        NAV_ITEMS.forEach(function (n) {
                            if (!kw || n.label.toLowerCase().indexOf(kw) !== -1 || n.id.indexOf(kw) !== -1) {
                                rows.push({ tag: "导航", title: n.label, sub: "切换至 " + n.label + " 模块", view: n.id });
                            }
                        });
                        State.routes.forEach(function (r) {
                            var text = (r.route_id + " " + r.route_name + " " + r.service_name + " " + r.uri).toLowerCase();
                            if (!kw || text.indexOf(kw) !== -1) {
                                rows.push({ tag: "路由", title: r.route_name || r.route_id, sub: r.route_id + " → " + r.uri, view: "routes" });
                            }
                        });
                        State.services.forEach(function (s) {
                            var text = (s.service_key + " " + s.service_name + " " + s.uri).toLowerCase();
                            if (!kw || text.indexOf(kw) !== -1) {
                                rows.push({ tag: "上游", title: s.service_name, sub: s.service_key + " · " + s.uri, view: "upstreams" });
                            }
                        });
                        State.plugins.forEach(function (p) {
                            var text = (p.plugin_code + " " + p.plugin_name + " " + p.description).toLowerCase();
                            if (!kw || text.indexOf(kw) !== -1) {
                                rows.push({ tag: "插件", title: p.plugin_name, sub: p.plugin_code + " · " + (p.enabled ? "已启用" : "已停用"), view: "plugins" });
                            }
                        });
                        if (rows.length === 0) {
                            listEl.innerHTML = '<div class="gw-well gw-muted" style="text-align:center;padding:20px">未检索到匹配项</div>';
                            return;
                        }
                        listEl.innerHTML = rows.slice(0, 12).map(function (item, idx) {
                            return '<button type="button" class="gw-well gw-flex gw-between gw-items-center" data-qs-idx="' + idx + '" style="width:100%;text-align:left;cursor:pointer">' +
                                '<div class="gw-min-w-0"><div style="font-weight:600;font-size:13px">' + Utils.esc(item.title) + '</div>' +
                                '<div class="mono gw-muted gw-truncate" style="font-size:12px">' + Utils.esc(item.sub) + "</div></div>" +
                                '<span class="gw-pill gw-pill-slate">' + Utils.esc(item.tag) + "</span></button>";
                        }).join("");
                        listEl.querySelectorAll("[data-qs-idx]").forEach(function (btn) {
                            btn.addEventListener("click", function () {
                                var item = rows[Number(btn.getAttribute("data-qs-idx"))];
                                self.closeModal();
                                self.navigate(item.view);
                            });
                        });
                    };
                    Promise.all([
                        State.routes.length ? Promise.resolve(State.routes) : Api.request("/routes").then(function (d) { State.routes = d || []; }).catch(function () {}),
                        State.services.length ? Promise.resolve(State.services) : Api.request("/services").then(function (d) { State.services = d || []; }).catch(function () {}),
                        State.plugins.length ? Promise.resolve(State.plugins) : Api.request("/plugins").then(function (d) { State.plugins = d || []; }).catch(function () {})
                    ]).then(function () { renderMatches(input.value); });
                    input.addEventListener("input", function () { renderMatches(input.value); });
                    setTimeout(function () { input.focus(); }, 40);
                }
            });
        },
        openPublishModal: function () {
            var self = this;
            this.refreshMeta().then(function () {
                var items = State.pendingChanges;
                var nextRev = State.revision + 1;
                var listHtml = items.length === 0
                    ? '<div class="gw-well gw-muted" style="text-align:center;padding:18px">当前暂无未归档的变更条目，仍可直接触发全量快照归档并热重载数据面。</div>'
                    : '<div class="gw-stack-sm" style="max-height:220px;overflow-y:auto">' + items.map(function (c) {
                        var pillCls = c.action_type === "DELETE" ? "gw-pill-rose" : (c.action_type === "CREATE" ? "gw-pill-emerald" : "gw-pill-indigo");
                        return '<div class="gw-well gw-flex gw-between gw-items-center gw-gap-2">' +
                            '<div class="gw-flex gw-items-center gw-gap-2 gw-min-w-0">' +
                            '<span class="gw-pill mono ' + pillCls + '">' + Utils.esc(c.action_type) + "</span>" +
                            '<div class="gw-min-w-0"><div class="mono" style="font-size:12px;font-weight:600">' + Utils.esc(c.resource) + "</div>" +
                            '<div class="gw-muted gw-truncate" style="font-size:12px">' + Utils.esc(c.detail) + "</div></div></div>" +
                            '<span class="mono gw-faint" style="font-size:11px;flex-shrink:0">' + Utils.esc(c.time_text) + "</span></div>";
                    }).join("") + "</div>";

                self.openModal({
                    title: "发布配置快照并热推送数据面",
                    sub: "目标版本 rev #" + nextRev + " · 将持久化全量回滚快照并通知 " + State.gatewayBaseUrl + " 热加载",
                    body: listHtml +
                        '<div class="gw-grid gw-grid-2" style="margin-top:6px">' +
                        '<label class="gw-field"><span class="gw-label">操作人</span><input id="gw-pub-operator" class="gw-input" value="admin" maxlength="64"></label>' +
                        '<label class="gw-field"><span class="gw-label">发布说明（可选）</span><input id="gw-pub-summary" class="gw-input" placeholder="例如：灰度比例调整与限流策略上线" maxlength="256"></label>' +
                        "</div>",
                    footer: '<button type="button" class="gw-btn" id="gw-pub-cancel">取消</button>' +
                        '<button type="button" class="gw-btn gw-btn-primary" id="gw-pub-submit">立即发布至 rev #' + nextRev + "</button>",
                    onReady: function (body, footer) {
                        footer.querySelector("#gw-pub-cancel").addEventListener("click", function () { self.closeModal(); });
                        var submitBtn = footer.querySelector("#gw-pub-submit");
                        submitBtn.addEventListener("click", function () {
                            submitBtn.disabled = true;
                            submitBtn.textContent = "正在推送...";
                            var operator = body.querySelector("#gw-pub-operator").value.trim() || "admin";
                            var summary = body.querySelector("#gw-pub-summary").value.trim();
                            Api.request("/releases/publish", {
                                method: "POST",
                                body: { operator: operator, summary: summary }
                            }).then(function (res) {
                                State.revision = (res && res.release) ? res.release.revision : nextRev;
                                State.pendingChanges = [];
                                State.gatewayOnline = !!(res && res.gateway_synced);
                                self.syncHeaderBadges();
                                self.closeModal();
                                self.toast(res && res.message ? res.message : "发布成功", res && res.gateway_synced ? "ok" : "warn");
                                if (State.view === "overview" || State.view === "debugger") {
                                    self.navigate(State.view, null, true);
                                }
                            }).catch(function (err) {
                                submitBtn.disabled = false;
                                submitBtn.textContent = "立即发布至 rev #" + nextRev;
                                self.toast("发布失败：" + err.message, "err");
                            });
                        });
                    }
                });
            });
        }
    };

    window.GatewayIcons = Icons;
    window.GatewayUtils = Utils;
    window.GatewayApi = Api;
    window.GatewayTheme = Theme;
    window.GatewayState = State;
    window.GatewayShell = Shell;

    document.addEventListener("DOMContentLoaded", function () {
        Shell.init();
    });
})();
