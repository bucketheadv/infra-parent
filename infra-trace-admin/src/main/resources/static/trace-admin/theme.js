(function () {
    "use strict";

    var STORAGE_KEY = "infra-trace-theme";
    var VALID_THEMES = { default: true, google: true };

    function readSavedTheme() {
        try {
            var saved = window.localStorage.getItem(STORAGE_KEY);
            return VALID_THEMES[saved] ? saved : "default";
        } catch (e) {
            return "default";
        }
    }

    function saveTheme(theme) {
        try {
            window.localStorage.setItem(STORAGE_KEY, theme);
        } catch (e) {}
    }

    function syncButtons(theme) {
        document.querySelectorAll("[data-theme-choice]").forEach(function (btn) {
            var active = btn.getAttribute("data-theme-choice") === theme;
            btn.classList.toggle("active", active);
            btn.setAttribute("aria-pressed", String(active));
        });
    }

    function applyTheme(theme, emit) {
        var next = VALID_THEMES[theme] ? theme : "default";
        if (next === "default") {
            document.documentElement.removeAttribute("data-theme");
        } else {
            document.documentElement.setAttribute("data-theme", next);
        }
        saveTheme(next);
        syncButtons(next);
        if (emit) {
            window.dispatchEvent(new CustomEvent("infra-trace-theme-change", {
                detail: { theme: next }
            }));
        }
    }

    function init() {
        var initial = document.documentElement.getAttribute("data-theme") || readSavedTheme();
        applyTheme(initial, false);

        document.querySelectorAll("[data-theme-choice]").forEach(function (btn) {
            btn.addEventListener("click", function () {
                var target = btn.getAttribute("data-theme-choice");
                var current = document.documentElement.getAttribute("data-theme") || "default";
                if (target !== current) {
                    applyTheme(target, true);
                }
            });
        });

        window.addEventListener("storage", function (ev) {
            if (ev.key === STORAGE_KEY) {
                applyTheme(ev.newValue || "default", true);
            }
        });
    }

    window.InfraTraceTheme = {
        get: function () {
            return document.documentElement.getAttribute("data-theme") || "default";
        },
        set: function (theme) {
            applyTheme(theme, true);
        }
    };

    if (document.readyState === "loading") {
        document.addEventListener("DOMContentLoaded", init);
    } else {
        init();
    }
})();
