/* AulaCita — dashboard Resumen (Bento Grid estilo Talmo) */
export function mount(root, context = {}) {
    if (!root || !root.querySelector("#hero-date")) return () => {};
    const apiRequest = context.apiRequest || window.apiRequest;
    if (!apiRequest) throw new Error("No se pudo inicializar la sesión de AulaCita.");

    const notice = root.querySelector("#notice");
    const controller = new AbortController();
    const { signal } = controller;
    const roleNames = {
        ROLE_ADMINISTRADOR: "ADMINISTRADOR", ROLE_SUPERADMINISTRADOR: "SUPERADMINISTRADOR",
        ROLE_SECRETARIA: "SECRETARIA", ROLE_DIRECTOR: "DIRECTOR",
        ROLE_DOCENTE: "DOCENTE", ROLE_APODERADO: "APODERADO"
    };
    const DAY_START = 8 * 60;   // 08:00
    const DAY_END = 19 * 60;    // 19:00
    const SNAP = 15;

    let identity = {};
    let role = "";
    let appointments = [];
    let teachers = [];
    let rooms = [];
    let roomByAppt = new Map();
    let timelineFilter = "TODOS";
    let teacherQuery = "";
    let disposed = false;
    let refreshTimer = null;

    function showNotice(msg, isError = false) {
        notice.textContent = msg;
        notice.className = `alert ${isError ? "alert-error" : "alert-success"}`;
        notice.hidden = false;
        clearTimeout(showNotice._t);
        showNotice._t = setTimeout(() => notice.hidden = true, 5000);
    }
    function clear(el) { while (el.firstChild) el.removeChild(el.firstChild); }
    function esc(s) { return escapeHtml(s); }
    function limaToday() { return todayLima(); }
    function limaNowMinutes() {
        const parts = new Intl.DateTimeFormat("en-GB", { timeZone: "America/Lima", hour: "2-digit", minute: "2-digit", hour12: false }).format(new Date());
        const [h, m] = parts.split(":").map(Number);
        return h * 60 + m;
    }
    function toMin(t) { const [h, m] = String(t).slice(0, 5).split(":").map(Number); return h * 60 + m; }
    function minToTime(min) { return `${String(Math.floor(min / 60)).padStart(2, "0")}:${String(min % 60).padStart(2, "0")}`; }
    function statusClass(s) { return s.toLowerCase().replaceAll(" ", "-"); }
    function normalizeSearch(value) {
        return String(value ?? "").normalize("NFD").replace(/[\u0300-\u036f]/g, "").toLowerCase().trim();
    }

    /* ---------- Carga de datos ---------- */
    async function loadAll() {
        const [me, appts, teachersData, mapData] = await Promise.all([
            apiRequest("/auth/me", { signal }),
            loadAllAppointments(),
            apiRequest("/docentes", { signal }).catch(() => []),
            apiRequest("/mapa", { signal }).catch(() => ({ rooms: [] }))
        ]);
        identity = me;
        role = identity.roles.map(a => roleNames[a]).find(Boolean) || "";
        appointments = appts;
        teachers = teachersData || [];
        rooms = mapData.rooms || [];
        roomByAppt = new Map();
        for (const room of rooms) {
            for (const appt of room.appointments || []) roomByAppt.set(appt.id, room);
        }
    }

    async function loadAllAppointments() {
        const items = [];
        for (let page = 0; page < 50; page++) {
            const batch = await apiRequest(`/citas?pagina=${page}&limite=100`, { signal });
            items.push(...batch);
            if (batch.length < 100) break;
        }
        return items;
    }

    /* ---------- Hero ---------- */
    function renderHero() {
        const today = limaToday();
        const todayAppts = appointments.filter(a => a.date === today);
        const pending = appointments.filter(a => a.status === "Pendiente").length;
        root.querySelector("#hero-date").textContent =
            new Intl.DateTimeFormat("es-PE", { weekday: "long", day: "numeric", month: "long", year: "numeric" })
                .format(new Date());
        root.querySelector("#hero-sub").textContent =
            `${todayAppts.length} citas hoy · ${pending} pendientes de confirmación`;
    }

    /* ---------- KPIs ---------- */
    function weekRange() {
        const today = new Date(`${limaToday()}T12:00:00Z`);
        const dow = today.getUTCDay() || 7;
        const monday = new Date(today); monday.setUTCDate(today.getUTCDate() - dow + 1);
        const sunday = new Date(monday); sunday.setUTCDate(monday.getUTCDate() + 6);
        return { from: monday.toISOString().slice(0, 10), to: sunday.toISOString().slice(0, 10) };
    }

    function renderKPIs() {
        const { from, to } = weekRange();
        const week = appointments.filter(a => a.date >= from && a.date <= to);
        const today = limaToday();
        const todayAppts = appointments.filter(a => a.date === today);
        const pending = appointments.filter(a => a.status === "Pendiente");
        const done = week.filter(a => a.status === "Completada");
        const finalizadas = week.filter(a => ["Completada", "No asistió"].includes(a.status));

        root.querySelector("#kpi-week").textContent = String(week.length);
        root.querySelector("#kpi-week-sub").textContent = `${todayAppts.length} hoy`;
        root.querySelector("#kpi-pending").textContent = String(pending.length);
        root.querySelector("#kpi-pending-sub").textContent = pending.length ? "Requieren tu atención" : "Todo al día";
        root.querySelector("#kpi-done").textContent = String(done.length);
        root.querySelector("#kpi-done-sub").textContent = finalizadas.length
            ? `${Math.round(done.length / finalizadas.length * 100)}% de las finalizadas` : "Sin citas finalizadas";
        root.querySelector("#kpi-teachers").textContent = String(teachers.length);
        const withToday = new Set(todayAppts.map(a => a.teacherId)).size;
        root.querySelector("#kpi-teachers-sub").textContent = `${withToday} con citas hoy`;

        // Sparkline: línea de área blanca (estilo Talmo)
        const spark = root.querySelector("#kpi-spark");
        clear(spark);
        const perDay = [];
        for (let i = 0; i < 7; i++) {
            const d = new Date(`${from}T12:00:00Z`); d.setUTCDate(d.getUTCDate() + i);
            const key = d.toISOString().slice(0, 10);
            perDay.push(week.filter(a => a.date === key).length);
        }
        const max = Math.max(...perDay, 1);
        const W = 200, H = 44, pad = 4;
        const pts = perDay.map((v, i) => [
            pad + (i / 6) * (W - pad * 2),
            H - pad - (v / max) * (H - pad * 2 - 6)
        ]);
        const line = pts.map((p, i) => `${i ? "L" : "M"}${p[0].toFixed(1)},${p[1].toFixed(1)}`).join(" ");
        const area = `${line} L${pts[6][0].toFixed(1)},${H} L${pts[0][0].toFixed(1)},${H} Z`;
        const areaEl = document.createElementNS("http://www.w3.org/2000/svg", "path");
        areaEl.setAttribute("d", area);
        areaEl.setAttribute("fill", "rgba(255,255,255,0.14)");
        spark.append(areaEl);
        const lineEl = document.createElementNS("http://www.w3.org/2000/svg", "path");
        lineEl.setAttribute("d", line);
        lineEl.setAttribute("fill", "none");
        lineEl.setAttribute("stroke", "#FFFFFF");
        lineEl.setAttribute("stroke-width", "2.2");
        lineEl.setAttribute("stroke-linecap", "round");
        lineEl.setAttribute("stroke-linejoin", "round");
        spark.append(lineEl);
        const dot = document.createElementNS("http://www.w3.org/2000/svg", "circle");
        dot.setAttribute("cx", pts[6][0]); dot.setAttribute("cy", pts[6][1]); dot.setAttribute("r", "3.2");
        dot.setAttribute("fill", "#FFFFFF");
        spark.append(dot);

        const cap = root.querySelector("#kpi-week-cap");
        if (cap) {
            const capacity = 40;
            cap.textContent = `${Math.min(100, Math.round(week.length / capacity * 100))}% de capacidad semanal`;
        }
    }

    /* ---------- Timeline ---------- */
    function renderTimelineHours() {
        const wrap = root.querySelector("#timeline-hours");
        clear(wrap);
        for (let m = DAY_START; m <= DAY_END; m += 60) {
            const span = document.createElement("span");
            span.textContent = minToTime(m);
            span.style.left = `${((m - DAY_START) / (DAY_END - DAY_START)) * 100}%`;
            wrap.append(span);
        }
    }

    function todayAppointments() {
        const today = limaToday();
        return appointments
            .filter(a => a.date === today)
            .sort((a, b) => `${a.date}T${a.startTime}`.localeCompare(`${b.date}T${b.startTime}`));
    }

    function renderTimeline() {
        const body = root.querySelector("#timeline-body");
        clear(body);
        const today = todayAppointments();
        const now = limaNowMinutes();

        const teacherIds = [...new Set(today.map(a => a.teacherId))];
        const rows = teachers.filter(t => teacherIds.includes(t.id));
        if (!rows.length) {
            body.innerHTML = '<p class="muted empty-state">No hay docentes con citas hoy.</p>';
            return;
        }

        rows.forEach((teacher, rowIndex) => {
            const row = document.createElement("div");
            row.className = "timeline-row";

            const label = document.createElement("div");
            label.className = "timeline-teacher";
            const av = document.createElement("span");
            av.className = "avatar sm";
            av.textContent = initials(teacher.name);
            const name = document.createElement("span");
            name.textContent = teacher.name;
            name.style.overflow = "hidden"; name.style.textOverflow = "ellipsis"; name.style.whiteSpace = "nowrap";
            label.append(av, name);
            row.append(label);

            const track = document.createElement("div");
            track.className = "timeline-track";
            track.style.position = "relative";
            track.style.height = "52px";

            const teacherAppts = today.filter(a => a.teacherId === teacher.id)
                .filter(a => timelineFilter === "TODOS"
                    || (timelineFilter === "PENDIENTES" && a.status === "Pendiente")
                    || (timelineFilter === "CONFIRMADAS" && a.status === "Confirmada"));

            for (const appt of teacherAppts) {
                const start = toMin(appt.startTime);
                const end = toMin(appt.endTime);
                if (end <= DAY_START || start >= DAY_END) continue;
                const left = Math.max(0, (start - DAY_START) / (DAY_END - DAY_START) * 100);
                const width = Math.min(100 - left, (end - start) / (DAY_END - DAY_START) * 100);
                const block = document.createElement("div");
                block.className = `appt-block ${statusClass(appt.status)}`;
                block.style.left = `${left}%`;
                block.style.width = `${Math.max(width, 2)}%`;
                block.dataset.apptId = appt.id;
                block.innerHTML = `<div class="appt-time">${fmtTime(appt.startTime)}–${fmtTime(appt.endTime)}</div>
                    <div class="appt-title">${esc(appt.student)}</div>`;
                block.title = `${appt.code} · ${appt.student} · ${appt.status}`;
                block.addEventListener("pointerdown", e => startDrag(e, block, appt, track), { signal });
                block.addEventListener("click", () => { if (!block.dataset.dragged) openApptDrawer(appt); }, { signal });
                track.append(block);
            }

            if (now >= DAY_START && now <= DAY_END && rowIndex === 0) {
                const line = document.createElement("div");
                line.className = "timeline-now";
                line.style.left = `${(now - DAY_START) / (DAY_END - DAY_START) * 100}%`;
                track.append(line);
            }
            row.append(track);
            body.append(row);
        });
    }

    /* ---------- Drag & drop ---------- */
    function startDrag(e, block, appt, track) {
        if (role === "APODERADO") return;
        if (!["Pendiente", "Confirmada"].includes(appt.status)) return;
        e.preventDefault();
        const startX = e.clientX;
        const origStart = toMin(appt.startTime);
        const origEnd = toMin(appt.endTime);
        const duration = origEnd - origStart;
        const rect = track.getBoundingClientRect();
        const pxPerMinLocal = rect.width / (DAY_END - DAY_START);
        let delta = 0;
        block.classList.add("dragging");
        block.dataset.dragged = "1";

        function onMove(ev) {
            const dx = ev.clientX - startX;
            delta = Math.round((dx / pxPerMinLocal) / SNAP) * SNAP;
            const clamped = Math.max(DAY_START - origStart, Math.min(DAY_END - origEnd, delta));
            const left = Math.max(0, (origStart + clamped - DAY_START) / (DAY_END - DAY_START) * 100);
            const width = duration / (DAY_END - DAY_START) * 100;
            block.style.left = `${left}%`;
            block.style.width = `${width}%`;
            block.querySelector(".appt-time").textContent = `${minToTime(origStart + clamped)}–${minToTime(origEnd + clamped)}`;
        }
        function onUp() {
            window.removeEventListener("pointermove", onMove);
            window.removeEventListener("pointerup", onUp);
            block.classList.remove("dragging");
            setTimeout(() => delete block.dataset.dragged, 50);
            if (delta === 0) { renderTimeline(); return; }
            const clamped = Math.max(DAY_START - origStart, Math.min(DAY_END - origEnd, delta));
            shiftAppointment(appt, clamped);
        }
        window.addEventListener("pointermove", onMove, { signal });
        window.addEventListener("pointerup", onUp, { signal });
    }

    async function shiftAppointment(appt, minutes) {
        try {
            await apiRequest(`/citas/${appt.id}/desplazar`, {
                method: "POST",
                signal,
                body: JSON.stringify({ minutes, version: appt.version })
            });
            showToast(`Cita movida ${minutes > 0 ? "+" : ""}${minutes} min`, {
                actionLabel: "Deshacer",
                onAction: () => shiftAppointment(appt, -minutes).then(() => loadAll().then(renderAll))
            });
            await loadAll();
            renderAll();
        } catch (error) {
            if (!disposed) {
                showToast(error.message);
                renderTimeline();
            }
        }
    }

    /* ---------- Siguiente cita ---------- */
    function renderNextUp() {
        const now = limaNowMinutes();
        const upcoming = todayAppointments()
            .filter(a => ["Pendiente", "Confirmada"].includes(a.status))
            .filter(a => toMin(a.startTime) >= now - 30)
            .sort((a, b) => a.startTime.localeCompare(b.startTime));

        const next = upcoming[0];
        const countdown = root.querySelector("#next-up-countdown");
        const title = root.querySelector("#next-up-title");
        const meta = root.querySelector("#next-up-meta");
        const shiftBtn = root.querySelector("#next-up-shift");
        const openBtn = root.querySelector("#next-up-open");
        const list = root.querySelector("#next-up-list");
        clear(meta); clear(list);

        if (!next) {
            countdown.textContent = "Sin citas próximas";
            title.textContent = "No hay entrevistas pendientes por confirmar.";
            shiftBtn.hidden = true; openBtn.hidden = true;
            return;
        }

        const startMin = toMin(next.startTime);
        const diff = startMin - now;
        countdown.textContent = diff <= 0 ? "En curso / ahora" : `En ${Math.floor(diff / 60)}h ${diff % 60}min`;
        title.textContent = `${next.student} · ${next.teacher}`;
        const room = roomByAppt.get(next.id);
        const pills = [
            `${fmtTime(next.startTime)}–${fmtTime(next.endTime)}`,
            next.modality === "VIRTUAL" ? "Virtual" : "Presencial",
            next.status,
            room ? room.name : null
        ].filter(Boolean);
        for (const p of pills) {
            const el = document.createElement("span");
            el.className = "meta-pill";
            el.textContent = p;
            meta.append(el);
        }
        const stack = document.createElement("span");
        stack.className = "avatar-stack";
        const av1 = document.createElement("span"); av1.className = "avatar sm"; av1.textContent = initials(next.teacher);
        const av2 = document.createElement("span"); av2.className = "avatar sm"; av2.textContent = initials(next.student);
        stack.append(av1, av2);
        meta.append(stack);

        const canShift = role !== "APODERADO" && ["Pendiente", "Confirmada"].includes(next.status);
        shiftBtn.hidden = !canShift;
        openBtn.hidden = false;
        shiftBtn.onclick = () => shiftAppointment(next, 15);
        openBtn.onclick = () => openApptDrawer(next);

        for (const later of upcoming.slice(1, 3)) {
            const item = document.createElement("button");
            item.type = "button";
            item.className = "next-up-item";
            item.style.width = "100%"; item.style.textAlign = "left";
            item.style.background = "transparent"; item.style.border = "0"; item.style.cursor = "pointer";
            item.innerHTML = `<span class="t">${fmtTime(later.startTime)}</span>
                <span class="grow"><span class="who" style="display:block">${esc(later.student)}</span>
                <span class="what" style="display:block">${esc(later.teacher)}</span></span>`;
            item.addEventListener("click", () => openApptDrawer(later));
            list.append(item);
        }
    }

    /* ---------- Drawer de cita ---------- */
    function openApptDrawer(appt) {
        const room = roomByAppt.get(appt.id);
        const active = ["Pendiente", "Confirmada"].includes(appt.status);
        const canAct = role !== "APODERADO";
        const html = `
            <dl class="kv">
                <dt>Código</dt><dd class="mono">${esc(appt.code)}</dd>
                <dt>Horario</dt><dd class="mono">${fmtTime(appt.startTime)} – ${fmtTime(appt.endTime)}</dd>
                <dt>Estado</dt><dd><span class="badge ${appt.status === "Confirmada" ? "green" : appt.status === "Pendiente" ? "amber" : "gray"}">${esc(appt.status)}</span></dd>
                <dt>Modalidad</dt><dd>${appt.modality === "VIRTUAL" ? "Virtual" : "Presencial"}</dd>
                <dt>Estudiante</dt><dd>${esc(appt.student)}</dd>
                <dt>Docente</dt><dd>${esc(appt.teacher)}</dd>
                ${room ? `<dt>Ambiente</dt><dd>${esc(room.name)}</dd>` : ""}
                <dt>Motivo</dt><dd>${esc(appt.reason)}</dd>
            </dl>`;
        const foot = active && canAct ? `
            <button class="btn btn-ghost btn-sm" id="d-shift-back" type="button">−15 min</button>
            <button class="btn btn-ghost btn-sm" id="d-shift-fwd" type="button">+15 min</button>
            <span class="grow"></span>
            <a class="btn btn-primary btn-sm" href="/citas">Abrir en Citas</a>` :
            `<a class="btn btn-primary btn-sm" href="/citas">Abrir en Citas</a>`;
        openDrawer(`Cita ${appt.code}`, `${appt.student} · ${appt.teacher}`, html, foot);
        root.querySelector("#d-shift-back")?.addEventListener("click", () => shiftAppointment(appt, -15), { signal });
        root.querySelector("#d-shift-fwd")?.addEventListener("click", () => shiftAppointment(appt, 15), { signal });
    }

    /* ---------- Progreso ---------- */
    function renderProgress() {
        const wrap = root.querySelector("#progress-bars");
        clear(wrap);
        const total = appointments.length || 1;
        const completadas = appointments.filter(a => a.status === "Completada").length;
        const confirmadas = appointments.filter(a => a.status === "Confirmada").length;
        const asistencia = appointments.filter(a => ["Completada", "No asistió"].includes(a.status)).length;
        const pctAsistencia = Math.round(asistencia / total * 1000) / 10;

        const big = root.querySelector("#progress-big");
        if (big) big.textContent = `${pctAsistencia.toFixed(1)}%`;

        const groups = [
            ["Completadas", completadas, "green"],
            ["Confirmadas", confirmadas, "blue"],
            ["Asistencia", asistencia, ""]
        ];
        for (const [label, count, cls] of groups) {
            const pct = Math.round(count / total * 100);
            const row = document.createElement("div");
            row.innerHTML = `
                <div class="row between small" style="margin-bottom:6px">
                    <span style="font-weight:600">${label}</span>
                    <span class="mono muted">${count} · ${pct}%</span>
                </div>
                <div class="progress-track"><div class="progress-fill ${cls}" style="width:${pct}%"></div></div>`;
            wrap.append(row);
        }

        // Onda doble estilo Talmo
        const wave = root.querySelector("#progress-wave");
        if (wave) {
            clear(wave);
            const W = 300, H = 60;
            const mk = (amp, phase, opacity) => {
                let d = "";
                for (let x = 0; x <= W; x += 6) {
                    const y = H / 2 + Math.sin((x / W) * Math.PI * 4 + phase) * amp
                            + Math.sin((x / W) * Math.PI * 9 + phase * 2) * amp * 0.35;
                    d += `${x === 0 ? "M" : "L"}${x},${y.toFixed(1)} `;
                }
                const p = document.createElementNS("http://www.w3.org/2000/svg", "path");
                p.setAttribute("d", d);
                p.setAttribute("fill", "none");
                p.setAttribute("stroke", "#161618");
                p.setAttribute("stroke-width", "1.6");
                p.setAttribute("opacity", opacity);
                p.setAttribute("stroke-linecap", "round");
                wave.append(p);
            };
            mk(16, 0, 0.9);
            mk(10, 2.1, 0.35);
        }
    }

    /* ---------- Docentes ---------- */
    function renderTeachers() {
        const wrap = root.querySelector("#teacher-list");
        clear(wrap);
        const { from, to } = weekRange();
        const week = appointments.filter(a => a.date >= from && a.date <= to);
        const stats = teachers.map(t => ({
            ...t,
            count: week.filter(a => a.teacherId === t.id).length
        })).sort((a, b) => b.count - a.count);
        if (!stats.length) {
            wrap.innerHTML = '<p class="muted small">Sin docentes registrados.</p>';
            return;
        }
        const filtered = stats.filter(teacher => normalizeSearch(teacher.name).includes(teacherQuery));
        if (!filtered.length) {
            wrap.innerHTML = '<p class="muted small">No hay docentes que coincidan con la búsqueda.</p>';
            return;
        }
        const max = Math.max(...stats.map(s => s.count), 1);
        for (const t of filtered) {
            const pct = Math.round(t.count / max * 100);
            const dots = Math.min(5, Math.max(1, Math.ceil(t.count / 2)));
            const row = document.createElement("div");
            row.innerHTML = `
                <div class="row between small">
                    <span style="font-weight:600;display:flex;align-items:center;gap:8px">
                        <span class="avatar sm">${initials(t.name)}</span>${esc(t.name)}
                    </span>
                    <span class="mono muted">${t.count} citas</span>
                </div>
                <div class="progress-track mt-1"><div class="progress-fill" style="width:${pct}%"></div></div>
                <div class="capacity-dots mt-1">${Array.from({ length: 5 }, (_, i) => `<i class="${i < dots ? "on" : ""}"></i>`).join("")}</div>`;
            wrap.append(row);
        }
    }

    /* ---------- Mapa preview ---------- */
    function renderMapPreview() {
        const el = root.querySelector("#map-preview");
        if (!rooms.length) {
            el.innerHTML = '<p class="muted small" style="padding:16px">Plano no disponible.</p>';
            return;
        }
        renderSchoolMap(el, rooms, { onRoomClick: room => {
            const appts = room.appointments || [];
            const html = `<dl class="kv">
                <dt>Ambiente</dt><dd>${esc(room.name)}</dd>
                <dt>Estado</dt><dd>${esc(room.state)}</dd>
                ${room.teacherName ? `<dt>Docente</dt><dd>${esc(room.teacherName)}</dd>` : ""}
            </dl>` + (appts.length
                ? `<div class="section-title mt-2">Citas hoy</div>` + appts.map(a =>
                    `<p class="small" style="padding:6px 0;border-bottom:1px solid var(--line)"><span class="mono">${fmtTime(a.startTime)}–${fmtTime(a.endTime)}</span> · ${esc(a.student)} · ${esc(a.status)}</p>`).join("")
                : '<p class="muted small mt-2">Sin citas hoy.</p>');
            openDrawer(room.name, room.floor || "", html, `<a class="btn btn-primary btn-sm" href="/mapa">Abrir mapa completo</a>`);
        }});
        const svg = el.querySelector("svg");
        if (svg) { svg.style.width = "100%"; svg.style.height = "100%"; svg.setAttribute("preserveAspectRatio", "xMidYMid meet"); }
    }

    /* ---------- Filtros timeline ---------- */
    function bindFilters() {
        root.querySelector("#timeline-filters").addEventListener("click", e => {
            const btn = e.target.closest(".chip");
            if (!btn) return;
            root.querySelectorAll("#timeline-filters .chip").forEach(c => c.classList.remove("active"));
            btn.classList.add("active");
            timelineFilter = btn.dataset.filter;
            renderTimeline();
        });
    }

    function renderAll() {
        renderHero();
        renderKPIs();
        renderTimeline();
        renderNextUp();
        renderProgress();
        renderTeachers();
        renderMapPreview();
    }

    async function start() {
        try {
            await loadAll();
        } catch (error) {
            if (!disposed) showNotice(error.message, true);
            return;
        }
        if (disposed) return;
        renderTimelineHours();
        bindFilters();
        root.querySelector("#teacher-search").addEventListener("input", event => {
            teacherQuery = normalizeSearch(event.currentTarget.value);
            renderTeachers();
        }, { signal });
        renderAll();
        window.TalmoMotion?.enter(root);
        refreshTimer = window.setInterval(() => { renderTimeline(); renderNextUp(); }, 60000);
    }

    start();
    return () => {
        disposed = true;
        controller.abort();
        if (refreshTimer !== null) clearInterval(refreshTimer);
        window.TalmoMotion?.destroy(root);
    };
}
