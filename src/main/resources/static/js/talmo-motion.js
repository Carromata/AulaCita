/* AulaCita — shared, reduced-motion-aware Talmo motion */
(function () {
    "use strict";

    const entered = new WeakSet();
    const animationTimers = new WeakMap();
    const closingTimers = new WeakMap();
    const counters = new WeakMap();
    const activeCounters = new Set();
    const pathLengths = new WeakSet();
    const movingBars = new WeakSet();
    let observer;
    let navigationPending = false;

    const reducedMotion = () =>
        window.matchMedia?.("(prefers-reduced-motion: reduce)").matches ?? false;

    function duration(token, fallback) {
        const value = getComputedStyle(document.documentElement).getPropertyValue(token).trim();
        const parsed = Number.parseFloat(value);
        return Number.isFinite(parsed) ? parsed : fallback;
    }

    function clearTimer(map, element) {
        const timer = map.get(element);
        if (timer) window.clearTimeout(timer);
        map.delete(element);
    }

    function removeAfterAnimation(element, className, milliseconds) {
        let timers = animationTimers.get(element);
        if (!timers) {
            timers = new Map();
            animationTimers.set(element, timers);
        }
        const old = timers.get(className);
        if (old) window.clearTimeout(old);
        let timer;
        const finish = () => {
            window.clearTimeout(timer);
            element.classList.remove(className);
            timers.delete(className);
        };
        element.addEventListener("animationend", event => {
            if (event.target === element && event.elapsedTime * 1000 >= milliseconds - 20) finish();
        }, { once: true });
        timer = window.setTimeout(finish, milliseconds + 100);
        timers.set(className, timer);
    }

    function isVisible(element) {
        return !element.closest("[hidden]") && getComputedStyle(element).display !== "none";
    }

    function pageRoot(root = document) {
        if (root.matches?.("main.page, .login-card")) return root;
        return root.querySelector?.("main.page, .login-card") || null;
    }

    function enter(root = document) {
        const page = pageRoot(root);
        if (page && !entered.has(page)) {
            entered.add(page);
            if (!reducedMotion()) {
                page.classList.add("motion-page-enter");
                removeAfterAnimation(page, "motion-page-enter", duration("--dur-slow", 680));
            }
        }

        const scope = page || root;
        if (!scope?.querySelectorAll) return Promise.resolve();
        const targets = scope.querySelectorAll(
            ".phead, .module-hero, .bento > *, .kpis > *, .kpi-row > *, " +
            ".management-overview > *, .team-grid > *, .card, .kpi, .overview-card, .management-stat"
        );
        if (!reducedMotion()) {
            let index = 0;
            targets.forEach(target => {
                if (!isVisible(target) || entered.has(target)) return;
                entered.add(target);
                target.style.setProperty("--motion-stagger", `${Math.min(index, 12) * 45}ms`);
                target.classList.add("motion-stagger-enter");
                removeAfterAnimation(target, "motion-stagger-enter", duration("--dur-base", 420) + Math.min(index, 12) * 45);
                index += 1;
            });
        }
        animateMetrics(scope);
        animatePaths(scope);
        animateBars(scope);
        return Promise.resolve();
    }

    function destroy(root) {
        if (!root) return;
        const descendants = root.querySelectorAll
            ? Array.from(root.querySelectorAll(
                ".motion-page-enter, .motion-stagger-enter, .highlight-enter, .motion-modal-enter, .motion-modal-closing, .motion-room-pulse"
            ))
            : [];
        const elements = [root, ...descendants];
        elements.forEach(element => {
            const timers = animationTimers.get(element);
            if (timers) {
                timers.forEach(timer => window.clearTimeout(timer));
                animationTimers.delete(element);
            }
            clearTimer(closingTimers, element);
            element.classList.remove(
                "motion-page-enter", "motion-stagger-enter", "highlight-enter",
                "motion-modal-enter", "motion-modal-closing", "motion-closing", "motion-room-pulse"
            );
            element.style.removeProperty("--motion-stagger");
            if (element.matches?.(metricSelector)) {
                const state = counters.get(element);
                if (state?.frame) cancelAnimationFrame(state.frame);
                activeCounters.delete(element);
            }
        });
    }

    function cubicBezier(x, x1, y1, x2, y2) {
        const sample = (a, b, t) => 3 * a * (1 - t) ** 2 * t + 3 * b * (1 - t) * t ** 2 + t ** 3;
        const slope = (a, b, t) => 3 * a * (1 - t) ** 2 + 6 * (b - a) * (1 - t) * t + 3 * (1 - b) * t ** 2;
        let t = x;
        for (let i = 0; i < 6; i += 1) {
            const delta = sample(x1, x2, t) - x;
            const derivative = slope(x1, x2, t);
            if (Math.abs(delta) < 0.001 || Math.abs(derivative) < 0.001) break;
            t = Math.max(0, Math.min(1, t - delta / derivative));
        }
        return sample(y1, y2, t);
    }

    function parseNumber(text) {
        const match = text.trim().match(/^([^+\-\d]*)([+\-]?\d[\d.,\s\u00a0]*)(.*)$/);
        if (!match) return null;
        let numeric = match[2].replace(/[\s\u00a0]/g, "");
        const lastDot = numeric.lastIndexOf(".");
        const lastComma = numeric.lastIndexOf(",");
        const separator = Math.max(lastDot, lastComma);
        let decimalPlaces = 0;
        if (separator >= 0) {
            const tailLength = numeric.length - separator - 1;
            if (tailLength > 0 && tailLength <= 2) {
                decimalPlaces = tailLength;
                numeric = numeric.slice(0, separator).replace(/[.,]/g, "") + "." + numeric.slice(separator + 1);
            } else {
                numeric = numeric.replace(/[.,]/g, "");
            }
        }
        const value = Number(numeric);
        return Number.isFinite(value)
            ? { prefix: match[1], suffix: match[3], value, decimalPlaces }
            : null;
    }

    function formatNumber(value, parsed) {
        const formatted = new Intl.NumberFormat("es-PE", {
            minimumFractionDigits: parsed.decimalPlaces,
            maximumFractionDigits: parsed.decimalPlaces
        }).format(value);
        return `${parsed.prefix}${formatted}${parsed.suffix}`;
    }

    function animateCounter(element) {
        if (!element || !isVisible(element)) return;
        const raw = element.textContent.trim();
        const state = counters.get(element);
        if (state && (raw === state.lastRendered || raw === state.targetRaw)) return;
        const parsed = parseNumber(raw);
        if (!parsed) return;
        if (state?.frame) cancelAnimationFrame(state.frame);
        const nextState = { targetRaw: raw, lastRendered: raw, frame: 0 };
        counters.set(element, nextState);
        if (reducedMotion()) {
            nextState.lastRendered = formatNumber(parsed.value, parsed);
            element.textContent = nextState.lastRendered;
            return;
        }

        const durationMs = duration("--dur-chart", 950);
        const easingText = getComputedStyle(document.documentElement).getPropertyValue("--ease-talmo");
        const curve = easingText.match(/cubic-bezier\(\s*([\d.]+)\s*,\s*([\d.]+)\s*,\s*([\d.]+)\s*,\s*([\d.]+)\s*\)/);
        const bezier = curve ? curve.slice(1).map(Number) : [0.22, 1, 0.36, 1];
        const start = performance.now();
        activeCounters.add(element);
        const update = now => {
            const progress = Math.min(1, (now - start) / durationMs);
            const eased = cubicBezier(progress, ...bezier);
            nextState.lastRendered = formatNumber(parsed.value * eased, parsed);
            element.textContent = nextState.lastRendered;
            if (progress < 1) {
                nextState.frame = requestAnimationFrame(update);
            } else {
                nextState.frame = 0;
                nextState.lastRendered = formatNumber(parsed.value, parsed);
                element.textContent = nextState.lastRendered;
                activeCounters.delete(element);
            }
        };
        nextState.frame = requestAnimationFrame(update);
    }

    const metricSelector = [
        ".kpi__value", ".kpi-value", ".card-value", ".metric-value",
        ".overview-card strong:not(#appointment-next)", ".management-stat strong", "[data-count-up]"
    ].join(",");

    function matchesWithin(root, selector) {
        const elements = [];
        if (root.matches?.(selector)) elements.push(root);
        root.querySelectorAll?.(selector).forEach(element => elements.push(element));
        return elements;
    }

    function animateMetrics(root) {
        matchesWithin(root, metricSelector).forEach(animateCounter);
    }

    function animatePaths(root) {
        if (reducedMotion()) return;
        matchesWithin(root, "svg path, svg polyline").forEach(path => {
            if (pathLengths.has(path) || !path.closest(".spark, .sparkline, .wave-svg, .report-chart, [data-motion-chart]")) return;
            if (getComputedStyle(path).stroke === "none") return;
            try {
                const length = path.getTotalLength();
                if (!Number.isFinite(length) || length <= 0) return;
                pathLengths.add(path);
                path.style.strokeDasharray = `${length}`;
                path.style.strokeDashoffset = `${length}`;
                requestAnimationFrame(() => {
                    path.style.transition = `stroke-dashoffset ${duration("--dur-chart", 950)}ms var(--ease-talmo)`;
                    path.style.strokeDashoffset = "0";
                });
            } catch (error) {
                console.warn("No se pudo animar el trazo del gráfico.", error);
            }
        });
    }

    function animateBars(root) {
        matchesWithin(root, ".progress-fill, .report-bar--primary, .report-bar--secondary, .resumen-segments .is-full, .level i")
            .forEach(bar => {
                if (movingBars.has(bar)) return;
                movingBars.add(bar);
                if (reducedMotion()) return;
                bar.style.transition = "none";
                bar.style.transform = "scaleX(0)";
                bar.style.opacity = bar.matches(".resumen-segments .is-full") ? "0" : "";
                void bar.getBoundingClientRect();
                requestAnimationFrame(() => {
                    bar.style.removeProperty("transition");
                    bar.style.removeProperty("opacity");
                    bar.style.transform = "scaleX(1)";
                });
            });
    }

    function animateInserted(node) {
        if (!(node instanceof Element)) return;
        if (!reducedMotion()) {
            matchesWithin(node, ".toast").forEach(toast => {
                toast.classList.add("motion-toast-enter");
                requestAnimationFrame(() => requestAnimationFrame(() => {
                    toast.classList.remove("motion-toast-enter");
                }));
            });
        }
        const targets = matchesWithin(
            node,
            "tbody tr, .team-card, .task-card, .followup-case, .appointment-card, .appt-block, .planner-event, " +
            ".cal-item, .notification-item, .calendar-side-list > *, .resumen-teacher"
        );
        if (!reducedMotion()) {
            targets.forEach(target => {
                if (!isVisible(target)) return;
                if (entered.has(target)) {
                    if (target.matches(".task-card") && target.closest(".kanban-col")) {
                        target.classList.add("motion-kanban-settle");
                        removeAfterAnimation(target, "motion-kanban-settle", duration("--dur-fast", 220));
                    }
                    return;
                }
                entered.add(target);
                target.classList.add("highlight-enter");
                removeAfterAnimation(target, "highlight-enter", duration("--dur-base", 420));
            });
        }
        enter(node);
    }

    function openOverlay(element) {
        clearTimer(closingTimers, element);
        element.classList.remove("motion-modal-closing", "motion-closing");
        if (reducedMotion()) return;
        element.classList.add("motion-modal-enter");
        removeAfterAnimation(element, "motion-modal-enter", duration("--dur-base", 420));
    }

    function deferHidden(element) {
        if (!element.matches(".modal-backdrop, .pop, .drawer, .scrim, .finder")) return;
        if (element.dataset.motionFinalize === "true" || reducedMotion()) {
            delete element.dataset.motionFinalize;
            element.classList.remove("motion-modal-closing", "motion-closing", "motion-modal-enter");
            return;
        }
        clearTimer(closingTimers, element);
        element.dataset.motionClosing = "true";
        element.dataset.motionReveal = "true";
        element.removeAttribute("hidden");
        element.classList.remove("motion-modal-enter");
        element.classList.add(element.matches(".pop") ? "motion-closing" : "motion-modal-closing");
        const delay = element.matches(".pop") ? duration("--dur-fast", 220) : duration("--dur-fast", 220);
        closingTimers.set(element, window.setTimeout(() => {
            element.dataset.motionFinalize = "true";
            delete element.dataset.motionClosing;
            element.setAttribute("hidden", "");
            element.classList.remove("motion-modal-closing", "motion-closing", "motion-modal-enter");
            closingTimers.delete(element);
        }, delay));
    }

    function handleDialogState(dialog) {
        if (dialog.dataset.motionRestore === "true") {
            delete dialog.dataset.motionRestore;
            return;
        }
        if (dialog.dataset.motionFinalize === "true") {
            delete dialog.dataset.motionFinalize;
            dialog.classList.remove("motion-modal-closing", "motion-modal-enter");
            return;
        }
        if (dialog.open) {
            clearTimer(closingTimers, dialog);
            openOverlay(dialog);
            return;
        }
        if (reducedMotion() || !dialog.isConnected) return;
        dialog.dataset.motionRestore = "true";
        try {
            dialog.showModal();
        } catch (error) {
            console.warn("No se pudo mantener el diálogo visible durante su cierre.", error);
            return;
        }
        dialog.classList.remove("motion-modal-enter");
        dialog.classList.add("motion-modal-closing");
        closingTimers.set(dialog, window.setTimeout(() => {
            dialog.dataset.motionFinalize = "true";
            dialog.close();
            closingTimers.delete(dialog);
        }, duration("--dur-fast", 220)));
    }

    function animateRoom(room) {
        if (room.dataset.state !== "OCUPADO" || reducedMotion()) return;
        room.classList.remove("motion-room-pulse");
        void room.getBoundingClientRect();
        room.classList.add("motion-room-pulse");
        removeAfterAnimation(room, "motion-room-pulse", duration("--dur-chart", 950));
    }

    function installObserver() {
        if (!document.body || observer) return;
        observer = new MutationObserver(records => {
            records.forEach(record => {
                if (record.type === "attributes") {
                    const element = record.target;
                    if (record.attributeName === "hidden") {
                        if (element.hasAttribute("hidden")) deferHidden(element);
                            else if (element.dataset.motionReveal === "true") {
                                delete element.dataset.motionReveal;
                            } else {
                                clearTimer(closingTimers, element);
                                delete element.dataset.motionClosing;
                                if (element.matches(".modal-backdrop, .pop, .drawer, .scrim, .finder")) openOverlay(element);
                            }
                    } else if (record.attributeName === "open" && element.matches(".team-dialog")) {
                        handleDialogState(element);
                    } else if (record.attributeName === "data-state" && element.matches(".map-space")) {
                        animateRoom(element);
                    }
                    return;
                }
                if (record.target instanceof Element && record.target.matches(metricSelector)) {
                    animateCounter(record.target);
                }
                record.addedNodes.forEach(node => {
                    if (!(node instanceof Element)) return;
                    animateInserted(node);
                    if (node.matches(".modal-backdrop, .pop, .drawer, .scrim, .finder") && !node.hasAttribute("hidden")) {
                        openOverlay(node);
                    }
                    if (node.matches(".team-dialog") && node.open) openOverlay(node);
                    if (node.matches(".map-space")) animateRoom(node);
                });
            });
        });
        observer.observe(document.body, {
            childList: true,
            subtree: true,
            attributes: true,
            attributeFilter: ["hidden", "open", "data-state"]
        });
    }

    function animateDrawer(open) {
        const drawer = document.getElementById("drawer");
        const backdrop = document.getElementById("drawer-backdrop");
        if (!drawer) return Promise.resolve();
        if (open) {
            openOverlay(drawer);
            if (backdrop) openOverlay(backdrop);
            return Promise.resolve();
        }
        [drawer, backdrop].filter(Boolean).forEach(element => {
            element.classList.remove("motion-modal-enter");
            element.classList.add("motion-modal-closing");
        });
        return new Promise(resolve => window.setTimeout(resolve, duration("--dur-fast", 220)));
    }

    function remove(element) {
        if (!element) return Promise.resolve();
        if (reducedMotion()) {
            element.remove();
            return Promise.resolve();
        }
        element.setAttribute("aria-hidden", "true");
        element.inert = true;
        element.classList.add("motion-crud-exit");
        return new Promise(resolve => {
            let timer;
            const finish = () => {
                window.clearTimeout(timer);
                element.removeEventListener("animationend", finish);
                element.remove();
                resolve();
            };
            element.addEventListener("animationend", event => {
                if (event.target === element) finish();
            }, { once: true });
            timer = window.setTimeout(finish, duration("--dur-fast", 220) + 60);
        });
    }

    function leave(root = pageRoot()) {
        if (!root || reducedMotion()) return Promise.resolve();
        root.classList.remove("motion-page-enter");
        root.classList.add("motion-page-exit");
        return new Promise(resolve => {
            let timer;
            const finish = () => {
                window.clearTimeout(timer);
                root.removeEventListener("animationend", finish);
                resolve();
            };
            root.addEventListener("animationend", finish, { once: true });
            timer = window.setTimeout(finish, 180);
        });
    }

    function bindNavigation() {
        document.addEventListener("click", event => {
            const dismiss = event.target.closest?.(".toast button");
            dismiss?.closest(".toast")?.classList.add("motion-toast-closing");
        }, true);
        document.addEventListener("click", event => {
            if (event.defaultPrevented || event.button !== 0 || event.metaKey || event.ctrlKey || event.shiftKey || event.altKey) return;
            const searchResult = event.target.closest?.("#search-results .finder__item");
            if (searchResult?.href) {
                event.preventDefault();
                event.stopImmediatePropagation();
                const url = new URL(searchResult.href, window.location.href);
                if (url.origin !== window.location.origin) {
                    window.location.assign(url.href);
                    return;
                }
                const searchModal = document.getElementById("search-modal");
                if (searchModal) searchModal.hidden = true;
                navigateTo(url);
                return;
            }
            const anchor = event.target.closest?.("a[href]");
            if (!anchor || anchor.target && anchor.target !== "_self" || anchor.hasAttribute("download")) return;
            const url = new URL(anchor.href, window.location.href);
            if (url.origin !== window.location.origin || url.pathname === window.location.pathname && url.search === window.location.search) return;
            event.preventDefault();
            navigateTo(url);
        }, true);
    }

    function navigateTo(url) {
        if (navigationPending) return;
        navigationPending = true;
        leave().then(() => window.location.assign(url.href)).catch(() => window.location.assign(url.href));
    }

    function initialize() {
        installObserver();
        bindNavigation();
        enter(document);
    }

    const motion = window.TalmoMotion || {};
    motion.enter = enter;
    motion.leave = leave;
    motion.destroy = destroy;
    motion.animateDrawer = animateDrawer;
    motion.openDrawer = panel => {
        if (panel) {
            panel.hidden = false;
            openOverlay(panel);
        }
        return Promise.resolve();
    };
    motion.closeDrawer = panel => {
        if (!panel) return Promise.resolve();
        panel.classList.add("motion-modal-closing");
        return new Promise(resolve => window.setTimeout(() => {
            panel.hidden = true;
            panel.classList.remove("motion-modal-closing");
            resolve();
        }, duration("--dur-fast", 220)));
    };
    motion.remove = remove;
    motion.feedback = element => {
        if (!element || reducedMotion()) return;
        element.classList.add("highlight-enter");
        removeAfterAnimation(element, "highlight-enter", duration("--dur-base", 420));
    };
    window.TalmoMotion = motion;
    window.talmoMotion = motion;

    if (document.readyState === "loading") {
        document.addEventListener("DOMContentLoaded", initialize, { once: true });
    } else {
        initialize();
    }
    window.addEventListener("pagehide", () => {
        observer?.disconnect();
        observer = null;
        activeCounters.forEach(element => {
            const state = counters.get(element);
            if (state?.frame) cancelAnimationFrame(state.frame);
            activeCounters.delete(element);
        });
    });
    window.addEventListener("pageshow", installObserver);
})();
