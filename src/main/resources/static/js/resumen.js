(function () {
    "use strict";

    const root = document.getElementById("resumen-view");
    const notice = document.getElementById("resumen-notice");
    const DAY_START = 8 * 60;
    const DAY_END = 19 * 60;
    let data = null;
    let filter = "TODOS";
    let teacherQuery = "";

    function setState(state, message = "") {
        root.dataset.state = state;
        root.setAttribute("aria-busy", String(state === "loading"));
        notice.hidden = state !== "error";
        notice.textContent = message;
        notice.classList.toggle("resumen-error", state === "error");
        root.querySelectorAll(".kpis, .resumen-main-grid > *, .resumen-lower-grid > *, #next-card")
            .forEach(element => { element.dataset.state = state; });
    }

    async function load() {
        setState("loading");
        try {
            data = await window.apiRequest("/api/resumen");
            await render();
            setState("success");
            if (!data.timeline?.length) setState("empty");
            window.TalmoMotion?.enter(root);
        } catch (error) {
            setState("error", error.message || "No se pudo cargar el resumen.");
            document.getElementById("hero-sub").textContent = "No se pudo cargar la información del día.";
            ["kpi-citas", "kpi-confirmadas", "kpi-asistencia", "kpi-ocupacion"]
                .forEach(id => { document.getElementById(id).textContent = "No disponible"; });
            document.querySelectorAll(".resumen-kpi .kpi__foot, .resumen-kpi-focus .kpi__foot")
                .forEach(element => { element.textContent = "No se pudo cargar"; });
            document.getElementById("timeline-body").textContent = "No se pudo cargar la agenda.";
            document.getElementById("next-up-countdown").textContent = "Resumen no disponible";
            document.getElementById("next-up-title").textContent = "No se pudo consultar la siguiente cita.";
            document.getElementById("progress-big").textContent = "Progreso no disponible";
            setText("teacher-list", "No se pudo cargar la carga docente.");
            setText("map-preview", "No se pudo cargar el plano.");
        }
    }

    async function render() {
        const kpis = new Map((data.kpis || []).map(kpi => [kpi.id, kpi]));
        const day = kpis.get("citasDelDia");
        const confirmed = kpis.get("confirmadas");
        const attendance = kpis.get("asistencia");
        const occupancy = kpis.get("ocupacion");
        const date = data.fecha || window.todayLima();
        document.getElementById("hero-date").textContent = window.fmtDate(date);
        document.getElementById("hero-sub").textContent = `${day?.valor ?? 0} citas · agenda del día`;
        setKpi("citas", day, "Citas del día");
        setKpi("confirmadas", confirmed, "citas del día");
        setKpi("asistencia", attendance, "registros de asistencia");
        setKpi("ocupacion", occupancy, "espacios");
        renderSparkline(day?.serie || []);
        renderTimeline(data.timeline || [], data.cargaDocente || []);
        renderNext(data.siguienteCita, data.timeline || []);
        renderProgress(kpis, data.progreso);
        if (document.getElementById("teacher-list")) renderTeachers(data.cargaDocente || []);
        if (document.getElementById("map-preview")) await renderMap(data.mapa || [], date);
    }

    function setKpi(id, kpi, denominatorLabel) {
        document.getElementById(`kpi-${id}`).textContent = String(kpi?.valor ?? 0);
        const meta = document.getElementById(`kpi-${id}-meta`);
        meta.textContent = kpi?.porcentaje == null
            ? "Sin datos para calcular el porcentaje"
            : `${formatPercent(kpi.porcentaje)} de ${denominatorLabel}`;
    }

    function renderSparkline(values) {
        const svg = document.getElementById("kpi-spark");
        svg.replaceChildren();
        if (!values.length) {
            svg.setAttribute("aria-label", "Sin datos de citas para los últimos siete días.");
            return;
        }
        const width = 200, height = 44, padding = 4;
        const max = Math.max(1, ...values);
        const points = values.map((value, index) => [
            padding + index * (width - 2 * padding) / Math.max(1, values.length - 1),
            height - padding - value / max * (height - 2 * padding - 5)
        ]);
        const line = points.map((point, index) =>
            `${index ? "L" : "M"}${point[0].toFixed(2)},${point[1].toFixed(2)}`).join(" ");
        const path = document.createElementNS("http://www.w3.org/2000/svg", "path");
        path.setAttribute("d", line);
        path.setAttribute("pathLength", "1");
        path.setAttribute("fill", "none");
        path.setAttribute("stroke", "#FFFFFF");
        path.setAttribute("stroke-width", "2.5");
        path.setAttribute("stroke-linecap", "round");
        path.setAttribute("stroke-linejoin", "round");
        path.classList.add("sparkline-animated");
        svg.append(path);
        const last = points[points.length - 1];
        const dot = document.createElementNS("http://www.w3.org/2000/svg", "circle");
        dot.setAttribute("cx", last[0]);
        dot.setAttribute("cy", last[1]);
        dot.setAttribute("r", "3");
        dot.setAttribute("fill", "#FFFFFF");
        svg.append(dot);
        svg.setAttribute("aria-label", `Últimos siete días: ${values.join(", ")} citas.`);
    }

    function renderTimeline(appointments, teachers) {
        renderTimelineHours();
        const body = document.getElementById("timeline-body");
        body.replaceChildren();
        const groups = new Map();
        appointments.forEach(appointment => {
            if (filter !== "TODOS" && appointment.estado !== filter) return;
            const key = String(appointment.docenteId);
            if (!groups.has(key)) groups.set(key, []);
            groups.get(key).push(appointment);
        });
        if (!groups.size) {
            const message = document.createElement("p");
            message.className = "resumen-placeholder";
            message.textContent = appointments.length ? "No hay citas para este filtro." : "No hay citas programadas para este día.";
            body.append(message);
            return;
        }
        for (const [teacherId, items] of groups) {
            const row = document.createElement("div");
            row.className = "timeline-row resumen-timeline-row";
            const canOpenTeacher = !["docente", "apoderado"].includes(root.dataset.role);
            const label = document.createElement(canOpenTeacher ? "button" : "span");
            label.className = "timeline-teacher resumen-timeline-teacher";
            if (canOpenTeacher) label.type = "button";
            label.textContent = items[0].docente;
            if (canOpenTeacher) {
                label.setAttribute("aria-label", `Ver ficha de ${items[0].docente}`);
                label.addEventListener("click", () =>
                    window.TalmoSpaceDrawer.openTeacher(teacherId, data.fecha).catch(showError));
            }
            row.append(label);
            const track = document.createElement("div");
            track.className = "timeline-track resumen-timeline-track";
            track.dataset.teacherId = teacherId;
            items.forEach(appointment => {
                const start = toMinutes(appointment.horaInicio);
                const end = toMinutes(appointment.horaFin);
                if (end <= DAY_START || start >= DAY_END) return;
                const left = Math.max(0, (start - DAY_START) / (DAY_END - DAY_START) * 100);
                const right = Math.min(DAY_END, end);
                const block = document.createElement("button");
                block.className = `appt-block ${statusClass(appointment.estado)}`;
                block.type = "button";
                block.style.left = `${left}%`;
                block.style.width = `${Math.max(1.5, (right - Math.max(start, DAY_START)) / (DAY_END - DAY_START) * 100)}%`;
                block.innerHTML = `<span class="appt-time">${window.fmtTime(appointment.horaInicio)}–${window.fmtTime(appointment.horaFin)}</span><span class="appt-title">${window.escapeHtml(appointment.estudiante)}</span>`;
                block.title = `${appointment.codigo} · ${appointment.estudiante} · ${appointment.estado}`;
                block.addEventListener("click", () => {
                    if (block.dataset.dragged) {
                        delete block.dataset.dragged;
                        return;
                    }
                    openAppointment(appointment);
                });
                window.setupBlocks(block, appointment, track, {
                    onDrop: async ({ start, end }) => {
                        await window.apiRequest(`/api/citas/${appointment.id}/horario`, {
                            method: "PATCH",
                            body: JSON.stringify({
                                horaInicio: timeText(start),
                                horaFin: timeText(end),
                                version: appointment.version
                            })
                        });
                        await load();
                    }
                });
                track.append(block);
            });
            row.append(track);
            body.append(row);
        }
        positionNowLine(body);
    }

    function renderTimelineHours() {
        const hours = document.getElementById("timeline-hours");
        hours.replaceChildren();
        for (let minute = DAY_START; minute <= DAY_END; minute += 60) {
            const label = document.createElement("span");
            label.textContent = timeText(minute);
            label.style.left = `${(minute - DAY_START) / (DAY_END - DAY_START) * 100}%`;
            hours.append(label);
        }
    }

    function positionNowLine(body) {
        const now = limaMinutes();
        if (now < DAY_START || now > DAY_END) return;
        const line = document.createElement("div");
        line.className = "timeline-now";
        line.style.left = `${(now - DAY_START) / (DAY_END - DAY_START) * 100}%`;
        body.querySelectorAll(".timeline-track").forEach(track => track.append(line.cloneNode()));
    }

    function renderNext(next, appointments) {
        const countdown = document.getElementById("next-up-countdown");
        const title = document.getElementById("next-up-title");
        const reason = document.getElementById("next-up-reason");
        const meta = document.getElementById("next-up-meta");
        const later = document.getElementById("next-up-list");
        const shift = document.getElementById("next-up-shift");
        const open = document.getElementById("next-up-open");
        const postpone = document.getElementById("next-up-later");
        meta.replaceChildren();
        later.replaceChildren();
        if (!next) {
            countdown.textContent = "Agenda despejada";
            title.textContent = "No hay citas próximas.";
            reason.textContent = "";
            shift.hidden = open.hidden = postpone.hidden = true;
            document.querySelector(".next-up-later-label").hidden = true;
            return;
        }
        const diff = toMinutes(next.horaInicio) - limaMinutes();
        countdown.textContent = diff > 0
            ? `En ${Math.floor(diff / 60)} h ${diff % 60} min`
            : "En curso ahora";
        title.textContent = `${next.estudiante} · ${next.docente}`;
        reason.textContent = next.motivo || "Sin motivo especificado";
        [ `${window.fmtTime(next.horaInicio)}–${window.fmtTime(next.horaFin)}`,
            next.espacio || "Sin ambiente asignado", next.estado ].forEach(text => {
            const pill = document.createElement("span");
            pill.className = "meta-pill";
            pill.textContent = text;
            meta.append(pill);
        });
        shift.hidden = !next.accionesPermitidas?.includes("DESPLAZAR");
        open.hidden = false;
        postpone.hidden = false;
        document.querySelector(".next-up-later-label").hidden = false;
        shift.onclick = () => extendNext(next);
        open.onclick = () => openAppointment(next);
        postpone.onclick = () => postponeNext(next);
        const remaining = appointments.filter(item => item.id !== next.id
            && toMinutes(item.horaInicio) > toMinutes(next.horaInicio)).slice(0, 3);
        remaining.forEach(item => {
            const button = document.createElement("button");
            button.type = "button";
            button.className = "next-up-item";
            button.innerHTML = `<span class="t">${window.fmtTime(item.horaInicio)}</span><span class="grow"><span class="who">${window.escapeHtml(item.estudiante)}</span><span class="what">${window.escapeHtml(item.docente)}</span></span>`;
            button.addEventListener("click", () => openAppointment(item));
            later.append(button);
        });
    }

    function openAppointment(appointment) {
        const body = `<dl class="kv">
            <dt>Código</dt><dd class="mono">${window.escapeHtml(appointment.codigo)}</dd>
            <dt>Estudiante</dt><dd>${window.escapeHtml(appointment.estudiante)}</dd>
            <dt>Docente</dt><dd>${["docente", "apoderado"].includes(root.dataset.role)
                ? window.escapeHtml(appointment.docente)
                : `<button type="button" class="drawer-space-teacher" id="open-appt-teacher">${window.escapeHtml(appointment.docente)}</button>`}</dd>
            <dt>Horario</dt><dd>${window.fmtTime(appointment.horaInicio)}–${window.fmtTime(appointment.horaFin)}</dd>
            <dt>Espacio</dt><dd>${window.escapeHtml(appointment.espacio || "Sin ambiente asignado")}</dd>
            <dt>Estado</dt><dd>${window.escapeHtml(appointment.estado)}</dd>
            <dt>Motivo</dt><dd>${window.escapeHtml(appointment.motivo || "Sin motivo especificado")}</dd>
        </dl>`;
        window.TalmoDrawer.open(`Cita ${appointment.codigo}`, appointment.fecha || data.fecha, body,
            '<a class="btn btn-primary btn-sm" href="/citas">Abrir en Citas</a>');
        document.getElementById("open-appt-teacher")?.addEventListener("click", () =>
            window.TalmoSpaceDrawer.openTeacher(appointment.docenteId, data.fecha).catch(showError));
    }

    async function extendNext(appointment) {
        const start = toMinutes(appointment.horaInicio);
        const end = toMinutes(appointment.horaFin);
        if (end + SNAP > DAY_END) {
            window.showToast("La cita no puede extenderse más allá de las 19:00.");
            return;
        }
        try {
            await window.TalmoSchedule.change(appointment,
                timeText(start), timeText(end + SNAP), load);
        } catch (error) {
            showError(error);
        }
    }

    async function postponeNext(appointment) {
        try {
            await window.apiRequest("/api/resumen/siguiente-cita/posponer", {
                method: "POST",
                body: JSON.stringify({ citaId: appointment.id, minutos: 30 })
            });
            window.showToast("La cita se ocultará durante 30 minutos.");
            await load();
        } catch (error) {
            showError(error);
        }
    }

    function renderProgress(kpis, progress) {
        const bars = document.getElementById("progress-bars");
        bars.replaceChildren();
        const attendance = kpis.get("asistencia");
        const confirmed = kpis.get("confirmadas");
        const day = kpis.get("citasDelDia");
        const total = day?.valor || 0;
        const values = [
            ["Progreso semanal", progress?.actual || 0, progress?.comparativa || 0,
                progress?.porcentaje],
            ["Confirmadas", confirmed?.valor || 0, total, confirmed?.porcentaje],
            ["Asistencia", attendance?.valor || 0, total, attendance?.porcentaje]
        ];
        document.getElementById("progress-big").textContent =
            attendance?.porcentaje == null ? "Sin registros de asistencia" : formatPercent(attendance.porcentaje);
        for (const [label, value, , percent] of values) {
            const row = document.createElement("div");
            row.className = "resumen-progress-line";
            const percentage = percent == null ? 0 : Math.min(100, Math.max(0, percent));
            row.innerHTML = `<div><span>${label}</span><span class="mono muted">${value} · ${percent == null ? "Sin base" : formatPercent(percent)}</span></div><div class="progress-track"><div class="progress-fill" style="width:${percentage}%"></div></div>`;
            bars.append(row);
        }
        renderWave();
    }

    function renderWave() {
        const svg = document.getElementById("progress-wave");
        svg.replaceChildren();
        for (const [phase, opacity] of [[0, .9], [2.1, .4]]) {
            let pathData = "";
            for (let x = 0; x <= 300; x += 6) {
                const y = 30 + Math.sin(x / 300 * Math.PI * 4 + phase) * 13
                    + Math.sin(x / 300 * Math.PI * 9 + phase * 2) * 4;
                pathData += `${x ? "L" : "M"}${x},${y.toFixed(1)} `;
            }
            const path = document.createElementNS("http://www.w3.org/2000/svg", "path");
            path.setAttribute("d", pathData);
            path.setAttribute("fill", "none");
            path.setAttribute("stroke", "#0F172A");
            path.setAttribute("stroke-width", "1.5");
            path.setAttribute("opacity", opacity);
            svg.append(path);
        }
    }

    function renderTeachers(teachers) {
        const list = document.getElementById("teacher-list");
        if (!list) return;
        list.replaceChildren();
        if (!teachers.length) {
            list.textContent = "No hay docentes con carga para mostrar.";
            return;
        }
        const query = normalizeSearch(teacherQuery);
        const visibleTeachers = teachers.filter(teacher => normalizeSearch(teacher.nombre).includes(query));
        if (!visibleTeachers.length) {
            list.textContent = "No hay docentes que coincidan con la búsqueda.";
            return;
        }
        visibleTeachers.forEach(teacher => {
            const row = document.createElement("div");
            row.className = "resumen-teacher";
            const canOpenTeacher = root.dataset.role !== "docente";
            const name = document.createElement(canOpenTeacher ? "button" : "span");
            name.type = "button";
            name.className = "resumen-teacher__name";
            name.innerHTML = `<span class="avatar sm">${window.escapeHtml(window.initials(teacher.nombre))}</span><span class="grow">${window.escapeHtml(teacher.nombre)}</span><span class="mono muted">${teacher.citasSemana} citas</span>`;
            if (canOpenTeacher) {
                name.addEventListener("click", () =>
                    window.TalmoSpaceDrawer.openTeacher(teacher.docenteId, data.fecha).catch(showError));
            }
            const dots = document.createElement("div");
            dots.className = "resumen-segments";
            dots.setAttribute("aria-label", `${teacher.segmentosOcupados} de ${teacher.capacidad} segmentos ocupados`);
            for (let i = 0; i < 6; i++) {
                const dot = document.createElement("i");
                dot.classList.toggle("is-full", i < teacher.segmentosOcupados);
                dots.append(dot);
            }
            row.append(name, dots);
            list.append(row);
        });
    }

    async function renderMap(spaces, date) {
        const preview = document.getElementById("map-preview");
        if (!preview) return;
        try {
            await window.renderSchoolMap(preview, spaces, {
                onSpaceClick: space => window.TalmoSpaceDrawer.openSpace(space.id, date).catch(showError),
                onTeacherClick: id => window.TalmoSpaceDrawer.openTeacher(id, date).catch(showError)
            });
        } catch (error) {
            preview.textContent = error.message || "No se pudo cargar la vista previa.";
        }
    }

    function bindFilters() {
        document.getElementById("timeline-filters").addEventListener("click", event => {
            const button = event.target.closest("[data-filter]");
            if (!button) return;
            filter = button.dataset.filter;
            document.querySelectorAll("#timeline-filters [data-filter]")
                .forEach(item => item.classList.toggle("active", item === button));
            renderTimeline(data.timeline || [], data.cargaDocente || []);
        });
        document.getElementById("teacher-search")?.addEventListener("input", event => {
            teacherQuery = event.target.value;
            renderTeachers(data?.cargaDocente || []);
        });
    }

    function setText(id, value) {
        const element = document.getElementById(id);
        if (element) element.textContent = value;
    }

    function limaMinutes() {
        const [hour, minute] = new Intl.DateTimeFormat("en-GB", {
            timeZone: "America/Lima", hour: "2-digit", minute: "2-digit", hour12: false
        }).format(new Date()).split(":").map(Number);
        return hour * 60 + minute;
    }
    function toMinutes(value) {
        const [hours, minutes] = String(value).slice(0, 5).split(":").map(Number);
        return hours * 60 + minutes;
    }
    function timeText(value) {
        return `${String(Math.floor(value / 60)).padStart(2, "0")}:${String(value % 60).padStart(2, "0")}`;
    }
    function formatPercent(value) {
        return `${new Intl.NumberFormat("es-PE", { maximumFractionDigits: 1 }).format(value)}%`;
    }
    function statusClass(status) {
        return String(status || "").toLowerCase().replaceAll(" ", "-");
    }
    function normalizeSearch(value) {
        return String(value || "").normalize("NFD").replace(/\p{Diacritic}/gu, "").toLowerCase().trim();
    }
    function showError(error) {
        window.showToast(error?.message || "No se pudo completar la acción.");
    }

    bindFilters();
    load();
    window.setInterval(() => {
        if (data) {
            renderTimeline(data.timeline || [], data.cargaDocente || []);
            if (data.siguienteCita) renderNext(data.siguienteCita, data.timeline || []);
        }
    }, 60_000);
})();
