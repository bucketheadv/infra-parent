(function () {
    "use strict";

    const API_ROOT = "/api/gateway";

    function currentPage() {
        return document.body.dataset.page || "";
    }

    function api(path, options) {
        const opts = options || {};
        const method = opts.method || "GET";
        const request = {
            method: method,
            headers: Object.assign({ "Content-Type": "application/json" }, opts.headers || {})
        };
        const csrfToken = document.querySelector('meta[name="_csrf"]')?.content;
        const csrfHeader = document.querySelector('meta[name="_csrf_header"]')?.content;
        if (csrfToken && csrfHeader && !["GET", "HEAD", "OPTIONS"].includes(method.toUpperCase())) {
            request.headers[csrfHeader] = csrfToken;
        }
        if (opts.body !== undefined) {
            request.body = JSON.stringify(opts.body);
        }
        return fetch(API_ROOT + path, request).then(function (response) {
            return response.json().catch(function () { return {}; }).then(function (payload) {
                if (!response.ok) {
                    const error = new Error(payload.message || ("HTTP " + response.status));
                    error.status = response.status;
                    throw error;
                }
                return payload;
            });
        });
    }

    function escapeHtml(value) {
        return String(value === null || value === undefined ? "" : value)
            .replace(/&/g, "&amp;")
            .replace(/</g, "&lt;")
            .replace(/>/g, "&gt;")
            .replace(/"/g, "&quot;");
    }

    function trashIcon() {
        return '<svg viewBox="0 0 24 24" aria-hidden="true"><path d="M4 7h16M10 11v6m4-6v6M9 7l1-2h4l1 2m-9 0 1 13h10l1-13"/></svg>';
    }

    function confirmDanger(title, message, approveLabel) {
        const dialog = document.getElementById("gateway-confirm-dialog");
        if (!dialog || typeof dialog.showModal !== "function") return Promise.resolve(false);
        const titleEl = document.getElementById("gateway-confirm-title");
        const messageEl = document.getElementById("gateway-confirm-message");
        const cancel = document.getElementById("gateway-confirm-cancel");
        const approve = document.getElementById("gateway-confirm-approve");
        titleEl.textContent = title;
        messageEl.textContent = message;
        approve.textContent = approveLabel || "确认删除";
        return new Promise(function (resolve) {
            function finish(approved) {
                cancel.removeEventListener("click", onCancel);
                approve.removeEventListener("click", onApprove);
                dialog.removeEventListener("cancel", onCancel);
                dialog.removeEventListener("click", onBackdropClick);
                if (dialog.open) dialog.close();
                resolve(approved);
            }
            function onCancel(event) {
                if (event) event.preventDefault();
                finish(false);
            }
            function onApprove() { finish(true); }
            function onBackdropClick(event) {
                if (event.target === dialog) finish(false);
            }
            cancel.addEventListener("click", onCancel);
            approve.addEventListener("click", onApprove);
            dialog.addEventListener("cancel", onCancel);
            dialog.addEventListener("click", onBackdropClick);
            dialog.showModal();
            approve.focus();
        });
    }

    function toast(message, isError) {
        const el = document.getElementById("toast");
        if (!el) return;
        el.textContent = message;
        el.classList.toggle("error", !!isError);
        el.classList.add("show");
        clearTimeout(toast._timer);
        toast._timer = setTimeout(function () {
            el.classList.remove("show");
        }, 3200);
    }

    function badge(enabled) {
        return enabled
            ? '<span class="badge badge-enabled">启用</span>'
            : '<span class="badge badge-disabled">停用</span>';
    }

    function initRoutesPage() {
        const body = document.getElementById("routes-body");
        const empty = document.getElementById("routes-empty");
        const countLabel = document.getElementById("route-count-label");
        const search = document.getElementById("route-search");

        function render(routes) {
            const rows = routes.map(function (route) {
                return "<tr>" +
                    '<td><strong>' + escapeHtml(route.service_name) + '</strong><br><span class="table-muted mono">' + escapeHtml(route.service_key) + "</span></td>" +
                    '<td class="mono"><strong>' + escapeHtml(route.route_id) + "</strong></td>" +
                    '<td class="mono">' + escapeHtml(route.uri) + "</td>" +
                    "<td>" + escapeHtml(route.order) + "</td>" +
                    "<td>" + badge(!!route.enabled) + "</td>" +
                    '<td><div class="row-actions">' +
                    '<button type="button" data-edit="' + route.id + '">编辑</button>' +
                    '<button type="button" data-toggle="' + route.id + '" data-enabled="' + route.enabled + '">' +
                    (route.enabled ? "停用" : "启用") + "</button>" +
                    '<button type="button" class="row-delete-button" data-delete="' + route.id + '" data-delete-name="' + escapeAttribute(route.route_id) + '" title="删除路由" aria-label="删除路由">' + trashIcon() + '</button>' +
                    "</div></td></tr>";
            }).join("");

            body.innerHTML = rows;
            empty.hidden = rows.length !== 0;
            countLabel.textContent = rows.length
                ? "共 " + rows.length + " 条路由"
                : "暂无路由";
        }

        function load() {
            countLabel.textContent = "正在加载";
            return api("/routes").then(render).catch(function (error) {
                toast(error.message, true);
                countLabel.textContent = "加载失败";
            });
        }

        function applySearch() {
            const keyword = (search.value || "").trim().toLowerCase();
            const rows = body.querySelectorAll("tr");
            rows.forEach(function (row) {
                row.hidden = keyword && row.textContent.toLowerCase().indexOf(keyword) === -1;
            });
        }

        body.addEventListener("click", function (event) {
            const target = event.target.closest("button[data-edit], button[data-toggle], button[data-delete]");
            if (!target) return;
            const id = target.dataset.edit || target.dataset.toggle || target.dataset.delete;
            if (target.dataset.edit !== undefined) {
                window.location.href = "/routes/edit?id=" + encodeURIComponent(id);
            } else if (target.dataset.toggle !== undefined) {
                const enabled = target.dataset.enabled === "true";
                const change = function () {
                    return api("/routes/" + id + "/toggle", {
                        method: "POST",
                        body: { enabled: !enabled }
                    }).then(function () {
                        toast("路由已" + (enabled ? "停用" : "启用"));
                        return load();
                    }).catch(function (error) { toast(error.message, true); });
                };
                if (enabled) {
                    confirmDanger("停用路由规则？", "停用后，该规则将立即不再参与请求匹配和转发。", "确认停用")
                        .then(function (confirmed) { if (confirmed) return change(); });
                } else {
                    change();
                }
            } else if (target.dataset.delete !== undefined) {
                confirmDanger("删除路由规则？", "将永久删除“" + target.dataset.deleteName + "”，此操作不可恢复。")
                    .then(function (confirmed) {
                        if (!confirmed) return;
                        return api("/routes/" + id, { method: "DELETE" }).then(function () {
                            toast("路由已删除");
                            return load();
                        });
                    })
                    .catch(function (error) { toast(error.message, true); });
            }
        });

        search.addEventListener("input", applySearch);
        document.getElementById("refresh-button").addEventListener("click", load);
        load();
    }

    function initServicesPage() {
        const body = document.getElementById("services-body");
        const empty = document.getElementById("services-empty");
        const countLabel = document.getElementById("service-count-label");

        function render(services) {
            const rows = services.map(function (service) {
                return "<tr>" +
                    '<td><strong>' + escapeHtml(service.service_name) + '</strong><br><span class="table-muted mono">' + escapeHtml(service.service_key) + "</span></td>" +
                    '<td class="mono">' + escapeHtml(service.uri) + "</td>" +
                    "<td>" + escapeHtml(service.route_count) + " 条</td>" +
                    '<td><div class="row-actions"><button type="button" data-edit-service="' + service.id + '">编辑</button>' +
                    '<button type="button" class="row-delete-button" data-delete-service="' + service.id + '" data-delete-name="' + escapeAttribute(service.service_name) + '" data-route-count="' + service.route_count + '" title="删除服务" aria-label="删除服务">' + trashIcon() + "</button></div></td>" +
                    "</tr>";
            }).join("");
            body.innerHTML = rows;
            empty.hidden = rows.length !== 0;
            countLabel.textContent = rows.length ? "共 " + rows.length + " 个服务" : "暂无服务";
        }

        function load() {
            countLabel.textContent = "正在加载";
            return api("/services").then(render).catch(function (error) {
                toast(error.message, true);
                countLabel.textContent = "加载失败";
            });
        }

        body.addEventListener("click", function (event) {
            const target = event.target.closest("button[data-edit-service], button[data-delete-service]");
            if (!target) return;
            const id = target.dataset.editService || target.dataset.deleteService;
            if (target.dataset.editService !== undefined) {
                window.location.href = "/services/edit?id=" + encodeURIComponent(id);
                return;
            }
            if (Number(target.dataset.routeCount) > 0) {
                confirmDanger(
                    "暂时无法删除服务",
                    "“" + target.dataset.deleteName + "” 下仍有 " + target.dataset.routeCount + " 条路由规则。请先删除或迁移这些规则。",
                    "我知道了"
                );
                return;
            }
            confirmDanger("删除后端服务？", "将永久删除“" + target.dataset.deleteName + "”。该服务当前没有路由规则。")
                .then(function (confirmed) {
                    if (!confirmed) return;
                    return api("/services/" + id, { method: "DELETE" }).then(function () {
                        toast("服务已删除");
                        return load();
                    });
                })
                .catch(function (error) { toast(error.message, true); });
        });
        load();
    }

    function initServiceEditPage() {
        const form = document.getElementById("service-form");
        const errorEl = document.getElementById("form-error");
        form.addEventListener("submit", function (event) {
            event.preventDefault();
            errorEl.textContent = "";
            if (!form.checkValidity()) {
                form.reportValidity();
                return;
            }
            const submit = document.getElementById("service-submit");
            submit.disabled = true;
            api("/services", {
                method: "POST",
                body: {
                    id: document.getElementById("service-id").value ? Number(document.getElementById("service-id").value) : null,
                    service_key: document.getElementById("service-key").value.trim(),
                    service_name: document.getElementById("service-name").value.trim(),
                    uri: document.getElementById("service-uri").value.trim()
                }
            }).then(function () {
                toast("服务已保存");
                window.location.href = "/services";
            }).catch(function (error) {
                errorEl.textContent = error.message;
                submit.disabled = false;
            });
        });
        document.getElementById("service-cancel").addEventListener("click", function () {
            window.location.href = "/services";
        });
    }

    const RULE_CATALOG = {
        predicate: {
            Path: { label: "请求路径", params: [{ key: "patterns", label: "路径规则", placeholder: "/api/order/**" }] },
            Method: { label: "请求方法", params: [{ key: "methods", label: "HTTP 方法", placeholder: "GET,POST" }] },
            Host: { label: "请求域名", params: [{ key: "patterns", label: "域名规则", placeholder: "**.example.com" }] },
            Header: { label: "请求头", params: [{ key: "header", label: "请求头名称", placeholder: "X-Channel" }, { key: "regexp", label: "匹配正则", placeholder: "mobile|web" }] },
            Query: { label: "查询参数", params: [{ key: "param", label: "参数名称", placeholder: "version" }, { key: "regexp", label: "匹配正则（可选）", placeholder: "v[0-9]+" }] },
            Cookie: { label: "Cookie", params: [{ key: "name", label: "Cookie 名称", placeholder: "tenant" }, { key: "regexp", label: "匹配正则", placeholder: "[a-z0-9-]+" }] },
            RemoteAddr: { label: "来源 IP", params: [{ key: "sources", label: "IP 或网段", placeholder: "192.168.1.0/24" }] }
        },
        filter: {
            StripPrefix: { label: "去除路径前缀", params: [{ key: "parts", label: "去除段数", placeholder: "1", inputType: "number" }] },
            PrefixPath: { label: "添加路径前缀", params: [{ key: "prefix", label: "前缀", placeholder: "/internal" }] },
            RewritePath: { label: "重写请求路径", params: [{ key: "regexp", label: "匹配正则", placeholder: "/api/(?<segment>.*)" }, { key: "replacement", label: "替换为", placeholder: "/${segment}" }] },
            SetPath: { label: "设置请求路径", params: [{ key: "template", label: "路径模板", placeholder: "/v1/order" }] },
            AddRequestHeader: { label: "新增请求头", params: [{ key: "name", label: "请求头名称", placeholder: "X-Source" }, { key: "value", label: "值", placeholder: "gateway" }] },
            SetRequestHeader: { label: "设置请求头", params: [{ key: "name", label: "请求头名称", placeholder: "X-Source" }, { key: "value", label: "值", placeholder: "gateway" }] },
            RemoveRequestHeader: { label: "移除请求头", params: [{ key: "name", label: "请求头名称", placeholder: "X-Internal" }] },
            AddRequestParameter: { label: "新增查询参数", params: [{ key: "name", label: "参数名称", placeholder: "source" }, { key: "value", label: "值", placeholder: "gateway" }] },
            RemoveRequestParameter: { label: "移除查询参数", params: [{ key: "name", label: "参数名称", placeholder: "debug" }] },
            AddResponseHeader: { label: "新增响应头", params: [{ key: "name", label: "响应头名称", placeholder: "X-Gateway" }, { key: "value", label: "值", placeholder: "infra" }] },
            SetResponseHeader: { label: "设置响应头", params: [{ key: "name", label: "响应头名称", placeholder: "Cache-Control" }, { key: "value", label: "值", placeholder: "no-store" }] },
            RemoveResponseHeader: { label: "移除响应头", params: [{ key: "name", label: "响应头名称", placeholder: "Server" }] }
        }
    };

    function escapeAttribute(value) {
        return escapeHtml(value).replace(/`/g, "&#96;");
    }

    function getRuleConfig(kind, type) {
        return RULE_CATALOG[kind][type];
    }

    function defaultRule(kind) {
        return { type: Object.keys(RULE_CATALOG[kind])[0], params: {} };
    }

    function ruleOptions(kind, selected) {
        return Object.keys(RULE_CATALOG[kind]).map(function (type) {
            const config = RULE_CATALOG[kind][type];
            return '<option value="' + type + '"' + (type === selected ? " selected" : "") + ">" + config.label + "</option>";
        }).join("");
    }

    function ruleParams(kind, type, params) {
        const config = getRuleConfig(kind, type);
        return config.params.map(function (param) {
            const value = params[param.key] || "";
            return '<label class="rule-param"><span>' + param.label + '</span>' +
                '<input data-rule-param="' + param.key + '" type="' + (param.inputType || "text") + '" ' +
                (param.inputType === "number" ? 'min="0" ' : "") +
                'value="' + escapeAttribute(value) + '" placeholder="' + escapeAttribute(param.placeholder) + '"></label>';
        }).join("");
    }

    function createRuleElement(kind, source) {
        const rule = source && getRuleConfig(kind, source.type) ? source : defaultRule(kind);
        const element = document.createElement("article");
        element.className = "route-rule";
        element.dataset.kind = kind;
        element.innerHTML = '<div class="rule-main"><label class="rule-type"><span>规则类型</span>' +
            '<select data-rule-type>' + ruleOptions(kind, rule.type) + '</select></label>' +
            '<button class="rule-delete-button" type="button" data-remove-rule title="移除此规则" aria-label="移除此规则">' + trashIcon() + "</button></div>" +
            '<div class="rule-params">' + ruleParams(kind, rule.type, rule.params || {}) + "</div>";
        return element;
    }

    function currentParams(ruleElement) {
        const params = {};
        ruleElement.querySelectorAll("[data-rule-param]").forEach(function (input) {
            params[input.dataset.ruleParam] = input.value;
        });
        return params;
    }

    function bindRuleList(kind, initialRules) {
        const list = document.getElementById(kind + "-rule-list");
        (Array.isArray(initialRules) ? initialRules : []).forEach(function (rule) {
            list.appendChild(createRuleElement(kind, rule));
        });
        document.querySelector('[data-add-rule="' + kind + '"]').addEventListener("click", function () {
            list.appendChild(createRuleElement(kind));
        });
        list.addEventListener("click", function (event) {
            const button = event.target.closest("[data-remove-rule]");
            if (button) button.closest(".route-rule").remove();
        });
        list.addEventListener("change", function (event) {
            if (!event.target.matches("[data-rule-type]")) return;
            const ruleElement = event.target.closest(".route-rule");
            ruleElement.querySelector(".rule-params").innerHTML = ruleParams(kind, event.target.value, currentParams(ruleElement));
        });
        return list;
    }

    function readRules(list, kind) {
        return Array.from(list.querySelectorAll(".route-rule")).map(function (element, index) {
            const type = element.querySelector("[data-rule-type]").value;
            const params = currentParams(element);
            const invalid = Object.keys(params).some(function (key) {
                const input = element.querySelector('[data-rule-param="' + key + '"]');
                return !input.value.trim() && !input.previousElementSibling.textContent.includes("可选");
            });
            if (invalid) throw new Error((kind === "predicate" ? "匹配条件" : "请求处理") + "第 " + (index + 1) + " 条的必填参数不能为空");
            return { type: type, params: params };
        });
    }

    function loadRouteServices() {
        const select = document.getElementById("route-service-id");
        const hint = document.getElementById("route-service-uri");
        const selectedId = select.dataset.selectedServiceId || "";
        return api("/services").then(function (services) {
            select.innerHTML = '<option value="">请选择后端服务</option>' + services.map(function (service) {
                return '<option value="' + service.id + '">' + escapeHtml(service.service_name) + "（" + escapeHtml(service.service_key) + ")</option>";
            }).join("");
            select.value = selectedId;
            function showUri() {
                const service = services.find(function (item) { return String(item.id) === select.value; });
                hint.textContent = service ? "目标地址：" + service.uri : "请先在“后端服务”中创建服务。";
            }
            select.addEventListener("change", showUri);
            showUri();
        }).catch(function (error) {
            select.innerHTML = '<option value="">服务加载失败</option>';
            hint.textContent = error.message;
        });
    }

    function initRouteEditPage() {
        const form = document.getElementById("route-form");
        const idField = document.getElementById("route-id");
        const errorEl = document.getElementById("form-error");
        const initialRules = window.gatewayRouteRules || {};
        const predicateList = bindRuleList("predicate", initialRules.predicates);
        const filterList = bindRuleList("filter", initialRules.filters);
        loadRouteServices();

        form.addEventListener("submit", function (event) {
            event.preventDefault();
            errorEl.textContent = "";

            if (!form.checkValidity()) {
                form.reportValidity();
                return;
            }

            let predicateRules;
            let filterRules;
            try {
                predicateRules = readRules(predicateList, "predicate");
                filterRules = readRules(filterList, "filter");
            } catch (error) {
                errorEl.textContent = error.message;
                return;
            }

            const payload = {
                id: idField.value ? Number(idField.value) : null,
                route_id: document.getElementById("route-route-id").value.trim(),
                service_id: Number(document.getElementById("route-service-id").value) || null,
                predicate_rules: predicateRules,
                filter_rules: filterRules,
                order: Number(document.getElementById("route-order").value || 0),
                enabled: document.getElementById("route-enabled").checked
            };

            const submit = document.getElementById("route-submit");
            submit.disabled = true;
            api("/routes", { method: "POST", body: payload })
                .then(function () {
                    toast("路由已保存");
                    window.location.href = "/";
                })
                .catch(function (error) {
                    errorEl.textContent = error.message;
                    submit.disabled = false;
                });
        });

        document.getElementById("route-cancel").addEventListener("click", function () {
            window.location.href = "/";
        });
    }

    document.addEventListener("DOMContentLoaded", function () {
        if (currentPage() === "services") {
            if (document.getElementById("service-form")) {
                initServiceEditPage();
            } else {
                initServicesPage();
            }
        } else if (currentPage() === "routes") {
            if (document.getElementById("route-form")) {
                initRouteEditPage();
            } else {
                initRoutesPage();
            }
        }
    });
})();
