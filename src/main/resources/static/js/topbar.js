/* AulaCita — topbar Talmo: nav, búsqueda, drawer, toasts */
(function () {
    "use strict";

    const api = "/api/v1";

    /* ---------- CSRF ---------- */
    function csrfToken() {
        const cookie = document.cookie.split("; ").find(v => v.startsWith("XSRF-TOKEN="));
        return cookie ? decodeURIComponent(cookie.substring("XSRF-TOKEN=".length)) : "";
    }

    window.apiRequest = async function (path, options = {}) {
        const headers = new Headers(options.headers || {});
        headers.set("Accept", "application/json");
        if (options.body && !(options.body instanceof FormData)) headers.set("Content-Type", "application/json");
        if (options.method && options.method !== "GET") headers.set("X-XSRF-TOKEN", csrfToken());
        const url = path.startsWith("/api/") ? path : `${api}${path}`;
        const response = await fetch(url, { ...options, headers });
        const payload = response.status === 204 ? null : await response.json().catch(() => null);
        if (!response.ok) throw new Error(payload?.message || `Error ${response.status}`);
        return payload?.data ?? payload;
    };

    window.setupBlocks = function (block, appointment, track, options = {}) {
        const canMove = options.canMove ?? appointment?.accionesPermitidas?.includes("DESPLAZAR");
        if (!canMove) return;
        let pointerStart = null;
        block.addEventListener("pointerdown", event => {
            if (event.button !== 0) return;
            pointerStart = { x: event.clientX, delta: 0 };
            block.setPointerCapture?.(event.pointerId);
        }, { signal: options.signal });
        block.addEventListener("pointermove", event => {
            if (!pointerStart) return;
            const stepWidth = track.clientWidth * 15 / 660;
            pointerStart.delta = Math.round((event.clientX - pointerStart.x) / stepWidth) * 15;
            block.style.transform = `translateX(${pointerStart.delta / 660 * track.clientWidth}px)`;
        }, { signal: options.signal });
        block.addEventListener("pointerup", async () => {
            if (!pointerStart) return;
            const delta = pointerStart.delta;
            pointerStart = null;
            block.style.transform = "";
            if (!delta) return;
            const start = blockMinutes(appointment.horaInicio) + delta;
            const end = start + blockMinutes(appointment.horaFin) - blockMinutes(appointment.horaInicio);
            if (start < 480 || end > 1140) {
                window.showToast?.("El ajuste debe quedar entre las 08:00 y las 19:00.");
                return;
            }
            block.dataset.dragged = "1";
            try {
                if (options.onDrop) {
                    await options.onDrop({ delta, start, end });
                } else {
                    await window.apiRequest(`/api/citas/${appointment.id}/horario`, {
                        method: "PATCH",
                        body: JSON.stringify({
                            horaInicio: blockTime(start),
                            horaFin: blockTime(end),
                            version: appointment.version
                        })
                    });
                    window.location.reload();
                }
            } catch (error) {
                if (options.onError) options.onError(error);
                else window.showToast?.(error.message || "No se pudo mover la cita.");
            }
        }, { signal: options.signal });
        block.addEventListener("pointercancel", () => {
            pointerStart = null;
            block.style.transform = "";
        }, { signal: options.signal });
    };

    function blockMinutes(value) {
        const [hour, minute] = String(value).slice(0, 5).split(":").map(Number);
        return hour * 60 + minute;
    }

    function blockTime(value) {
        return `${String(Math.floor(value / 60)).padStart(2, "0")}:${String(value % 60).padStart(2, "0")}:00`;
    }

    /* ---------- Tema oscuro ---------- */
    const root = document.documentElement;
    const themeToggle = document.getElementById("theme-toggle");
    function applyTheme(theme) {
        root.setAttribute("data-theme", theme);
        document.querySelectorAll(".icon-sun").forEach(el => el.classList.toggle("hidden", theme === "dark"));
        document.querySelectorAll(".icon-moon").forEach(el => el.classList.toggle("hidden", theme !== "dark"));
        themeToggle?.setAttribute("aria-label", `Cambiar a tema ${theme === "dark" ? "claro" : "oscuro"}`);
        themeToggle?.setAttribute("title", `Cambiar a tema ${theme === "dark" ? "claro" : "oscuro"}`);
    }
    const savedTheme = localStorage.getItem("aulacita-theme");
    applyTheme(savedTheme || (matchMedia("(prefers-color-scheme: dark)").matches ? "dark" : "light"));
    themeToggle?.addEventListener("click", event => {
        const next = root.getAttribute("data-theme") === "dark" ? "light" : "dark";
        localStorage.setItem("aulacita-theme", next);
        const bounds = themeToggle.getBoundingClientRect();
        root.style.setProperty("--theme-origin-x", `${event.clientX || bounds.left + bounds.width / 2}px`);
        root.style.setProperty("--theme-origin-y", `${event.clientY || bounds.top + bounds.height / 2}px`);
        const reduceMotion = matchMedia("(prefers-reduced-motion: reduce)").matches;
        if (!reduceMotion && document.startViewTransition) {
            document.startViewTransition(() => applyTheme(next));
        } else {
            applyTheme(next);
        }
    });

    /* ---------- Menús .pop ---------- */
    function positionPop(anchor, pop) {
        const r = anchor.getBoundingClientRect();
        pop.style.position = "fixed";
        pop.style.right = "auto";
        pop.style.bottom = "auto";
        const margin = 8;
        const width = pop.offsetWidth;
        const height = pop.offsetHeight;
        const left = Math.max(margin, Math.min(window.innerWidth - width - margin, r.right - width));
        const below = window.innerHeight - r.bottom - margin;
        const top = height <= below || r.top < height + margin
            ? Math.min(r.bottom + margin, window.innerHeight - height - margin)
            : r.top - height - margin;
        pop.style.left = `${left}px`;
        pop.style.top = `${Math.max(margin, top)}px`;
    }
    function bindMenu(anchorId, popId) {
        const anchor = document.getElementById(anchorId);
        const pop = document.getElementById(popId);
        const btn = anchor?.querySelector("button") || anchor;
        if (!anchor || !pop || !btn) return;
        pop.classList.remove("open");
        pop.setAttribute("hidden", "");
        btn.setAttribute("aria-expanded", "false");
        btn.addEventListener("click", e => {
            e.stopPropagation();
            const open = !pop.hidden;
            closeAllPops();
            if (!open) {
                pop.hidden = false;
                positionPop(anchor, pop);
                pop.classList.add("open");
                btn.setAttribute("aria-expanded", "true");
            }
        });
    }
    function closeAllPops() {
        document.querySelectorAll(".pop").forEach(pop => {
            pop.classList.remove("open");
            pop.setAttribute("hidden", "");
        });
        document.querySelectorAll(".pop-anchor > button[aria-controls]").forEach(button => {
            button.setAttribute("aria-expanded", "false");
        });
    }
    document.addEventListener("click", closeAllPops);
    document.addEventListener("keydown", e => { if (e.key === "Escape") closeAllPops(); });
    window.addEventListener("resize", closeAllPops, { passive: true });
    window.addEventListener("scroll", event => {
        if (!event.target.closest?.(".pop")) closeAllPops();
    }, { capture: true, passive: true });
    bindMenu("notif-anchor", "notif-menu");
    bindMenu("new-anchor", "new-menu");
    bindMenu("avatar-anchor", "avatar-menu");

    /* ---------- Navegación móvil ---------- */
    const topbar = document.getElementById("top");
    const navToggle = document.getElementById("nav-toggle");
    const primaryNav = document.getElementById("primary-nav");
    function setMobileNavOpen(open) {
        if (!topbar || !navToggle || !primaryNav) return;
        topbar.classList.toggle("is-nav-open", open);
        navToggle.setAttribute("aria-expanded", String(open));
        navToggle.setAttribute("aria-label", open ? "Cerrar navegación" : "Abrir navegación");
        navToggle.querySelector(".nav-toggle-open")?.classList.toggle("hidden", open);
        navToggle.querySelector(".nav-toggle-close")?.classList.toggle("hidden", !open);
    }
    navToggle?.addEventListener("click", () => {
        setMobileNavOpen(navToggle.getAttribute("aria-expanded") !== "true");
    });
    primaryNav?.querySelectorAll(".tnav__item").forEach(item => {
        item.addEventListener("click", () => setMobileNavOpen(false));
    });
    document.addEventListener("click", event => {
        if (topbar && !topbar.contains(event.target)) setMobileNavOpen(false);
    });
    document.addEventListener("keydown", event => {
        if (event.key === "Escape") setMobileNavOpen(false);
    });
    window.addEventListener("resize", () => {
        if (!window.matchMedia("(max-width: 768px)").matches) setMobileNavOpen(false);
    }, { passive: true });

    /* ---------- Pill indicador de la tnav ---------- */
    function moveTnavPill(item, animate = false) {
        const nav = document.querySelector(".tnav");
        const pill = nav?.querySelector(".tnav__pill");
        item ||= nav?.querySelector('.tnav__item[aria-current="page"]');
        if (!pill || !item) return;
        nav.querySelectorAll(".tnav__item").forEach(candidate => {
            candidate.classList.toggle("is-pill-target", candidate === item);
        });
        const navLeft = nav.getBoundingClientRect().left;
        const itemLeft = item.getBoundingClientRect().left;
        const target = {
            width: item.offsetWidth,
            x: itemLeft - navLeft,
            opacity: 1
        };
        const reducedMotion = window.matchMedia("(prefers-reduced-motion: reduce)").matches;
        if (animate && !reducedMotion && window.gsap) {
            window.gsap.to(pill, {
                ...target,
                duration: 0.72,
                ease: "elastic.out(1, 0.72)",
                overwrite: true
            });
            return;
        }
        if (window.gsap) window.gsap.set(pill, target);
        else {
            pill.style.width = `${target.width}px`;
            pill.style.transform = `translateX(${target.x}px)`;
            pill.style.opacity = String(target.opacity);
        }
    }
    function bindTnavPill() {
        const nav = document.querySelector(".tnav");
        if (!nav) return;
        const active = () => nav.querySelector('.tnav__item[aria-current="page"]');
        moveTnavPill(active());
        nav.querySelectorAll(".tnav__item").forEach(item => {
            item.addEventListener("pointerenter", () => moveTnavPill(item, true));
            item.addEventListener("focus", () => moveTnavPill(item, true));
        });
        nav.addEventListener("pointerleave", () => {
            const focused = nav.contains(document.activeElement) ? document.activeElement.closest(".tnav__item") : null;
            moveTnavPill(focused || active(), true);
        });
        nav.addEventListener("focusout", event => {
            if (nav.contains(event.relatedTarget) || nav.matches(":hover")) return;
            moveTnavPill(active(), true);
        });
    }
    window.addEventListener("load", bindTnavPill, { once: true });
    window.addEventListener("resize", () => moveTnavPill(), { passive: true });

    /* ---------- Notificaciones ---------- */
    async function refreshNotifications() {
        const badge = document.getElementById("notif-badge");
        const list = document.getElementById("notif-list");
        if (!badge || !list) return;
        try {
            const items = await apiRequest("/notificaciones/panel");
            const unread = items.filter(n => !n.read).length;
            badge.textContent = String(unread);
            badge.classList.toggle("hidden", unread === 0);
            list.innerHTML = "";
            if (!items.length) {
                list.innerHTML = '<div class="menu__item"><span class="muted small">Sin notificaciones.</span></div>';
                return;
            }
            for (const n of items.slice(0, 6)) {
                const el = document.createElement("a");
                el.className = "menu__item" + (n.read ? "" : " is-unread");
                el.href = "/notificaciones";
                el.style.flexDirection = "column";
                el.style.alignItems = "flex-start";
                el.style.gap = "2px";
                el.innerHTML = `<span style="font-weight:600;font-size:12.5px">${escapeHtml(n.title)}</span>
                    <span class="muted small" style="font-weight:400">${escapeHtml(n.message || "")}</span>`;
                list.append(el);
            }
        } catch (_) { /* silencioso */ }
    }
    function escapeHtml(s) {
        return String(s ?? "").replace(/[&<>"']/g, c => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" }[c]));
    }
    refreshNotifications();
    setInterval(refreshNotifications, 60000);

    /* ---------- Búsqueda global (finder) ---------- */
    const searchModal = document.getElementById("search-modal");
    const searchInput = document.getElementById("search-input");
    const searchResults = document.getElementById("search-results");
    let searchTimer = null;
    let searchIndex = -1;
    let searchItems = [];

    function openSearch() { searchModal.hidden = false; searchInput.focus(); }
    function closeSearch() { searchModal.hidden = true; searchInput.value = ""; searchResults.innerHTML = '<div class="finder__group">Escribe para buscar en toda la institución.</div>'; }
    document.getElementById("search-open")?.addEventListener("click", openSearch);
    searchModal?.addEventListener("click", e => { if (e.target === searchModal) closeSearch(); });
    document.addEventListener("keydown", e => {
        if ((e.metaKey || e.ctrlKey) && e.key.toLowerCase() === "k") { e.preventDefault(); openSearch(); }
        if (e.key === "Escape") { closeSearch(); closeDrawer(); }
    });

    function renderSearchResults(groups) {
        searchResults.innerHTML = "";
        searchItems = [];
        let total = 0;
        for (const group of groups) {
            if (!group.items?.length) continue;
            const label = document.createElement("div");
            label.className = "finder__group";
            label.textContent = group.label;
            searchResults.append(label);
            for (const item of group.items) {
                const btn = document.createElement("button");
                btn.type = "button";
                btn.className = "finder__item";
                btn.innerHTML = `<span class="finder__ico">${group.icon || "•"}</span>
                    <span style="flex:1"><span style="display:block;font-weight:600">${escapeHtml(item.title)}</span>
                    <span class="muted small" style="display:block">${escapeHtml(item.sub || "")}</span></span>`;
                btn.addEventListener("click", () => {
                    closeSearch();
                    if (item.href) window.location.href = item.href;
                    else item.action?.();
                });
                searchResults.append(btn);
                searchItems.push(btn);
                total++;
            }
        }
        if (!total) searchResults.innerHTML = '<div class="finder__group">Sin resultados para esa búsqueda.</div>';
        searchIndex = -1;
    }

    searchInput?.addEventListener("input", () => {
        clearTimeout(searchTimer);
        const q = searchInput.value.trim();
        if (q.length < 2) {
            searchResults.innerHTML = '<div class="finder__group">Escribe al menos 2 caracteres.</div>';
            return;
        }
        searchTimer = setTimeout(async () => {
            try {
                const data = await apiRequest(`/buscar?q=${encodeURIComponent(q)}`);
                renderSearchResults(data.groups || []);
            } catch (_) {
                searchResults.innerHTML = '<div class="finder__group">No se pudo completar la búsqueda.</div>';
            }
        }, 220);
    });
    searchInput?.addEventListener("keydown", e => {
        if (e.key === "ArrowDown" || e.key === "ArrowUp") {
            e.preventDefault();
            if (!searchItems.length) return;
            searchIndex = e.key === "ArrowDown"
                ? (searchIndex + 1) % searchItems.length
                : (searchIndex - 1 + searchItems.length) % searchItems.length;
            searchItems.forEach((el, i) => el.setAttribute("aria-selected", i === searchIndex ? "true" : "false"));
            searchItems[searchIndex]?.scrollIntoView({ block: "nearest" });
        } else if (e.key === "Enter" && searchIndex >= 0) {
            searchItems[searchIndex]?.click();
        }
    });

    /* ---------- Drawer ---------- */
    const drawer = document.getElementById("drawer");
    const drawerBackdrop = document.getElementById("drawer-backdrop");
    window.openDrawer = function (title, subtitle, bodyHtml, footHtml) {
        document.getElementById("drawer-title").textContent = title || "Detalle";
        document.getElementById("drawer-subtitle").textContent = subtitle || "";
        document.getElementById("drawer-body").innerHTML = bodyHtml || "";
        document.getElementById("drawer-foot").innerHTML = footHtml || "";
        drawer.hidden = false;
        drawerBackdrop.hidden = false;
        drawer.classList.add("open");
        drawerBackdrop.classList.add("open");
        drawer.setAttribute("aria-hidden", "false");
        if (window.gsap) {
            gsap.fromTo("#drawer", { xPercent: 12, opacity: 0.6 }, { xPercent: 0, opacity: 1, duration: 0.32, ease: "power3.out" });
            gsap.fromTo("#drawer-body > *", { y: 10, opacity: 0 }, { y: 0, opacity: 1, duration: 0.3, stagger: 0.04, delay: 0.08, ease: "power2.out" });
        }
    };
    window.closeDrawer = function () {
        drawer.classList.remove("open");
        drawerBackdrop.classList.remove("open");
        drawer.setAttribute("aria-hidden", "true");
        setTimeout(() => { drawer.hidden = true; drawerBackdrop.hidden = true; }, 200);
    };
    window.TalmoDrawer = {
        open(title, subtitle, bodyHtml, footHtml) {
            window.openDrawer(title, subtitle, bodyHtml, footHtml);
        },
        close() {
            window.closeDrawer();
        }
    };
    document.getElementById("drawer-close")?.addEventListener("click", closeDrawer);
    drawerBackdrop?.addEventListener("click", closeDrawer);

    /* ---------- Toasts ---------- */
    window.showToast = function (message, options = {}) {
        const root = document.getElementById("toast-root");
        if (!root) { alert(message); return; }
        const toast = document.createElement("div");
        toast.className = "toast";
        toast.innerHTML = `<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.4" stroke-linecap="round" stroke-linejoin="round"><path d="M20 6 9 17l-5-5"/></svg><span>${escapeHtml(message)}</span>`;
        if (options.actionLabel && options.onAction) {
            const btn = document.createElement("button");
            btn.type = "button";
            btn.textContent = options.actionLabel;
            btn.addEventListener("click", () => { options.onAction(); dismiss(); });
            toast.append(btn);
        }
        if (options.duration !== 0) setTimeout(dismiss, options.duration || 4200);
        function dismiss() {
            toast.style.transition = "opacity .25s, transform .25s";
            toast.style.opacity = "0";
            toast.style.transform = "translateY(8px)";
            setTimeout(() => toast.remove(), 260);
        }
        root.append(toast);
        while (root.children.length > 4) root.firstChild.remove();
    };

    /* ---------- Utilidades ---------- */
    window.escapeHtml = escapeHtml;
    window.fmtTime = t => String(t || "").slice(0, 5);
    window.fmtDate = d => new Intl.DateTimeFormat("es-PE", { weekday: "short", day: "numeric", month: "short", timeZone: "UTC" })
        .format(new Date(`${d}T12:00:00Z`)).replace(".", "");
    window.todayLima = () => new Intl.DateTimeFormat("en-CA", { timeZone: "America/Lima" }).format(new Date());
    window.getWeekDatesLima = function (offsetWeeks = 0) {
        const today = new Date(`${window.todayLima()}T12:00:00Z`);
        const dow = today.getUTCDay() || 7;
        const monday = new Date(today);
        monday.setUTCDate(today.getUTCDate() - dow + 1 + offsetWeeks * 7);
        return Array.from({ length: 7 }, (_, i) => {
            const d = new Date(monday);
            d.setUTCDate(monday.getUTCDate() + i);
            return d.toISOString().slice(0, 10);
        });
    };
    window.initials = name => (name || "?").split(/\s+/).filter(Boolean).slice(0, 2).map(w => w[0]).join("").toUpperCase();
})();
