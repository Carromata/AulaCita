export function mount(root, context = {}) {
    const apiRequest = context.apiRequest || window.apiRequest;
    if (!root) return () => {};
    const controller = new AbortController();
    let renderController = null;
    let monday = mondayOf(todayLima());
    let selectedDate = todayLima();
    let area = "TODOS";
    let data = { docentes: [], citas: [] };
    let pendingPlan = null;
    const notice = root.querySelector("#notice");
    const signal = controller.signal;
    if (typeof apiRequest !== "function") {
        showAgendaError("No se pudo iniciar el planificador. Recarga la página para volver a intentarlo.");
        return () => controller.abort();
    }
    const message = (text, error = false) => {
        notice.textContent = text;
        notice.className = `alert ${error ? "alert-error" : "alert-success"}`;
        notice.hidden = false;
        clearTimeout(message.timer);
        message.timer = setTimeout(() => { notice.hidden = true; }, 5000);
    };

    async function load() {
        const result = await apiRequest(`/api/planificador?desde=${monday}&area=${encodeURIComponent(area)}`, { signal });
        if (!result || !Array.isArray(result.docentes) || !Array.isArray(result.citas)
                || !Array.isArray(result.dias)) {
            throw new Error("La respuesta del planificador no tiene el formato esperado.");
        }
        data = result;
        const weekDates = Array.from({ length: 5 }, (_, i) => addDays(monday, i));
        if (!weekDates.includes(selectedDate)) selectedDate = preferredDate(weekDates);
        root.querySelector("#week-label").textContent =
            `${formatDate(data.desde)} - ${formatDate(data.hasta)}`;
        render();
        await loadFreeTeachers().catch(showFreeTeachersError);
    }

    async function loadFreeTeachers() {
        const date = selectedPlanDate();
        const result = await apiRequest(`/api/planificador/huecos?fecha=${date}&duracionMinutos=30&area=${encodeURIComponent(area)}`, { signal });
        if (!result || !Array.isArray(result.docentes)) {
            throw new Error("La respuesta de disponibilidad no tiene el formato esperado.");
        }
        const free = root.querySelector("#free-teachers");
        free.replaceChildren();
        const available = (result.docentes || []).filter(teacher => (teacher.huecos || []).length > 0);
        root.querySelector("#free-teacher-count").textContent = String(available.length);
        if (!available.length) {
            free.textContent = `No hay espacios libres de 30 minutos para el ${dateLabel(date)}.`;
            return;
        }
        for (const teacher of available.slice(0, 8)) {
            const row = document.createElement("div");
            row.className = "row";
            row.innerHTML = `<span class="avatar sm">${escapeText(initials(teacher.docente))}</span>
                <span class="grow small" style="font-weight:600">${escapeText(teacher.docente)}</span>
                <span class="badge green">${teacher.huecos.length} espacios</span>`;
            row.title = teacher.huecos.slice(0, 3).map(slot => `${slot.horaInicio.slice(0, 5)}-${slot.horaFin.slice(0, 5)}`).join(", ");
            free.append(row);
        }
    }

    function render() {
        renderController?.abort();
        renderController = new AbortController();
        const teachers = data.docentes || [];
        renderDaySelector();
        renderStats();
        renderTimeline(teachers, renderController.signal);
        window.TalmoMotion?.enter(root);
    }

    function renderDaySelector() {
        const selector = root.querySelector("#plan-day-selector");
        selector.replaceChildren();
        for (let offset = 0; offset < 5; offset++) {
            const date = addDays(monday, offset);
            const button = document.createElement("button");
            button.type = "button";
            button.className = `chip plan-day-button${date === selectedDate ? " active" : ""}`;
            button.dataset.date = date;
            button.setAttribute("aria-pressed", String(date === selectedDate));
            button.textContent = new Intl.DateTimeFormat("es-PE", {
                weekday: "short", day: "numeric", timeZone: "UTC"
            }).format(new Date(`${date}T12:00:00Z`));
            selector.append(button);
        }
    }

    function renderTimeline(teachers, renderSignal) {
        const timeline = root.querySelector("#planner");
        timeline.replaceChildren();
        renderTimelineHours();
        if (!teachers.length) {
            timeline.textContent = "No hay docentes disponibles para esta franja.";
            return;
        }
        const appointments = (data.citas || []).filter(item => item.fecha === selectedDate);
        for (const teacher of teachers) {
            const row = document.createElement("div");
            row.className = "timeline-row planner-timeline-row";
            const label = document.createElement("div");
            label.className = "timeline-teacher planner-timeline-teacher";
            label.textContent = teacher.nombre;
            const track = document.createElement("div");
            track.className = "timeline-track planner-timeline-track";
            track.dataset.teacherId = String(teacher.id);
            track.dataset.date = selectedDate;
            for (const appointment of appointments.filter(item => item.docenteId === teacher.id)) {
                const start = minutes(appointment.horaInicio);
                const end = minutes(appointment.horaFin);
                const clippedStart = Math.max(480, start);
                const clippedEnd = Math.min(1140, end);
                if (clippedEnd <= clippedStart) continue;
                const block = document.createElement("button");
                block.type = "button";
                block.className = `appt-block ${statusClass(appointment.estado)}`;
                block.style.left = `${((clippedStart - 480) / 660) * 100}%`;
                block.style.width = `${Math.max(1.5, ((clippedEnd - clippedStart) / 660) * 100)}%`;
                block.innerHTML = `<span class="appt-time">${escapeText(appointment.horaInicio.slice(0, 5))}</span>
                    <span class="appt-title">${escapeText(appointment.estudiante)}</span>`;
                block.title = `${appointment.codigo} · ${appointment.estudiante} · ${appointment.estado}`;
                window.setupBlocks(block, appointment, track, {
                    canMove: ["Pendiente", "Confirmada"].includes(appointment.estado),
                    signal: renderSignal,
                    onDrop: async ({ start: newStart }) => {
                        const plan = await apiRequest("/api/planificador/simulaciones", {
                            method: "POST",
                            signal,
                            body: JSON.stringify({
                                citaId: appointment.id, fechaDestino: appointment.fecha,
                                horaInicioDestino: timeText(newStart), modo: "CADENA_POSTERIOR",
                                version: appointment.version
                            })
                        });
                        showPlanConfirmation(plan);
                    },
                    onError: error => message(error.message, true)
                });
                track.append(block);
            }
            row.append(label, track);
            timeline.append(row);
        }
        positionNowLine(timeline);
    }

    function renderTimelineHours() {
        const hours = root.querySelector("#planner-hours");
        hours.replaceChildren();
        for (let minute = 480; minute <= 1140; minute += 60) {
            const label = document.createElement("span");
            label.textContent = timeText(minute);
            label.style.left = `${((minute - 480) / 660) * 100}%`;
            hours.append(label);
        }
    }

    function positionNowLine(timeline) {
        if (selectedDate !== todayLima()) return;
        const now = limaMinutes();
        if (now < 480 || now > 1140) return;
        const line = document.createElement("div");
        line.className = "timeline-now";
        line.style.left = `${((now - 480) / 660) * 100}%`;
        timeline.querySelectorAll(".timeline-track").forEach(track => track.append(line.cloneNode()));
    }

    function renderStats() {
        const box = root.querySelector("#day-stats");
        box.replaceChildren();
        const date = selectedPlanDate();
        const current = data.citas.filter(item => item.fecha === date);
        const day = (data.dias || []).find(item => item.fecha === date);
        root.querySelector("#stats-date").textContent = dateLabel(date);
        const entries = [
            ["Citas", current.length],
            ["Pendientes", current.filter(item => item.estado === "Pendiente").length],
            ["Confirmadas", current.filter(item => item.estado === "Confirmada").length],
            ["En atención", current.filter(item => item.estado === "En atención").length],
            ["Completadas", current.filter(item => item.estado === "Completada").length],
            ["Min. reservados", day?.minutosReservados ?? 0],
            ["Min. disponibles", day?.minutosDisponibles ?? 0]
        ];
        for (const [label, value] of entries) {
            const row = document.createElement("div");
            row.className = "row between";
            row.innerHTML = `<span class="small muted">${label}</span><b class="mono">${value}</b>`;
            box.append(row);
        }
    }

    function selectedPlanDate() {
        return selectedDate;
    }

    function exportWeek() {
        const rows = [["Fecha", "Código", "Estudiante", "Docente", "Inicio", "Fin", "Estado", "Modalidad"]];
        for (const appointment of data.citas) {
            rows.push([appointment.fecha, appointment.codigo, appointment.estudiante, appointment.docente,
                appointment.horaInicio, appointment.horaFin, appointment.estado, appointment.modalidad]);
        }
        const csv = rows.map(row => row.map(value => `"${String(value ?? "").replaceAll('"', '""')}"`).join(";")).join("\r\n");
        const link = document.createElement("a");
        const url = URL.createObjectURL(new Blob(["\uFEFF", csv], { type: "text/csv;charset=utf-8" }));
        link.href = url;
        link.download = `planificador-${data.desde}_${data.hasta}.csv`;
        link.click();
        URL.revokeObjectURL(url);
    }

    function showPlanConfirmation(plan) {
        pendingPlan = plan;
        const list = root.querySelector("#plan-movements");
        list.replaceChildren();
        for (const movement of plan.movimientos) {
            const row = document.createElement("li");
            row.textContent = `${movement.origen.fecha} ${movement.origen.horaInicio.slice(0, 5)} → ${movement.destino.fecha} ${movement.destino.horaInicio.slice(0, 5)}`;
            list.append(row);
        }
        root.querySelector("#plan-warning").textContent = plan.requiereConfirmacion
            ? "Este cambio desplaza citas en cadena. Confirma todos los movimientos para continuar."
            : "Confirma la reprogramación de esta cita.";
        root.querySelector("#plan-modal").hidden = false;
    }

    async function commitPlan() {
        if (!pendingPlan) return;
        try {
            await apiRequest("/api/planificador/reprogramaciones", {
                method: "POST", signal,
                body: JSON.stringify({ planId: pendingPlan.planId, confirmado: true })
            });
            pendingPlan = null;
            root.querySelector("#plan-modal").hidden = true;
            message("Reprogramación guardada.");
            await load();
        } catch (error) {
            message(error.message, true);
        }
    }

    root.querySelector("#week-prev").addEventListener("click", () => shiftWeek(-7), { signal });
    root.querySelector("#week-next").addEventListener("click", () => shiftWeek(7), { signal });
    root.querySelector("#export-week").addEventListener("click", exportWeek, { signal });
    root.querySelector("#plan-day-selector").addEventListener("click", event => {
        const button = event.target.closest("[data-date]");
        if (!button || button.dataset.date === selectedDate) return;
        selectedDate = button.dataset.date;
        render();
        loadFreeTeachers().catch(showFreeTeachersError);
    }, { signal });
    root.querySelector("#floor-filters").addEventListener("click", event => {
        const button = event.target.closest("[data-area]");
        if (!button) return;
        area = button.dataset.area;
        root.querySelectorAll("#floor-filters [data-area]").forEach(item => item.classList.toggle("active", item === button));
        load().catch(showLoadError);
    }, { signal });
    root.querySelector("#plan-cancel").addEventListener("click", () => {
        pendingPlan = null;
        root.querySelector("#plan-modal").hidden = true;
    }, { signal });
    root.querySelector("#plan-cancel-footer").addEventListener("click", () => root.querySelector("#plan-cancel").click(), { signal });
    root.querySelector("#plan-confirm").addEventListener("click", commitPlan, { signal });
    root.querySelector("#plan-modal").addEventListener("click", event => {
        if (event.target.id === "plan-modal") root.querySelector("#plan-cancel").click();
    }, { signal });

    function shiftWeek(days) {
        monday = addDays(monday, days);
        selectedDate = addDays(selectedDate, days);
        load().catch(showLoadError);
    }

    function showAgendaError(errorMessage) {
        const timeline = root.querySelector("#planner");
        if (timeline) {
            const text = document.createElement("p");
            text.className = "resumen-placeholder";
            text.setAttribute("role", "alert");
            text.textContent = errorMessage;
            const retry = document.createElement("button");
            retry.type = "button";
            retry.className = "btn btn--ghost btn--sm";
            retry.textContent = "Reintentar";
            retry.addEventListener("click", () => load().catch(showLoadError), { signal });
            timeline.replaceChildren(text, retry);
        }
        message(errorMessage, true);
    }
    function showFreeTeachersError(error) {
        if (signal.aborted) return;
        root.querySelector("#free-teachers").textContent =
            `No se pudo cargar la disponibilidad: ${error?.message || "Error desconocido."}`;
        root.querySelector("#free-teacher-count").textContent = "—";
        message(error?.message || "No se pudo cargar la disponibilidad.", true);
    }
    function showLoadError(error) {
        if (!signal.aborted) showAgendaError(error?.message || "No se pudo cargar la agenda.");
    }
    load().catch(showLoadError);
    return () => {
        controller.abort();
        renderController?.abort();
        clearTimeout(message.timer);
        window.TalmoMotion?.destroy(root);
    };
}

function todayLima() {
    const parts = new Intl.DateTimeFormat("en-CA", { timeZone: "America/Lima", year: "numeric", month: "2-digit", day: "2-digit" }).formatToParts(new Date());
    return `${parts.find(part => part.type === "year").value}-${parts.find(part => part.type === "month").value}-${parts.find(part => part.type === "day").value}`;
}
function limaMinutes() {
    const [hour, minute] = new Intl.DateTimeFormat("en-GB", {
        timeZone: "America/Lima", hour: "2-digit", minute: "2-digit", hour12: false
    }).format(new Date()).split(":").map(Number);
    return hour * 60 + minute;
}
function preferredDate(weekDates) {
    const today = todayLima();
    return weekDates.includes(today) ? today : weekDates[0];
}
function mondayOf(value) {
    const date = new Date(`${value}T12:00:00Z`);
    date.setUTCDate(date.getUTCDate() - ((date.getUTCDay() + 6) % 7));
    return date.toISOString().slice(0, 10);
}
function addDays(value, days) {
    const date = new Date(`${value}T12:00:00Z`);
    date.setUTCDate(date.getUTCDate() + days);
    return date.toISOString().slice(0, 10);
}
function minutes(value) {
    const [hour, minute] = String(value).slice(0, 5).split(":").map(Number);
    return hour * 60 + minute;
}
function statusClass(status) { return String(status || "").toLowerCase().replaceAll(" ", "-"); }
function timeText(value) { return `${String(Math.floor(value / 60)).padStart(2, "0")}:${String(value % 60).padStart(2, "0")}:00`; }
function formatDate(value) {
    return new Intl.DateTimeFormat("es-PE", { day: "2-digit", month: "short" })
        .format(new Date(`${value}T12:00:00Z`));
}
function dateLabel(value) {
    return new Intl.DateTimeFormat("es-PE", {
        weekday: "long", day: "numeric", month: "long", timeZone: "UTC"
    }).format(new Date(`${value}T12:00:00Z`));
}
function initials(value) { return String(value || "?").split(/\s+/).slice(0, 2).map(part => part[0] || "").join("").toUpperCase(); }
function escapeText(value) {
    return String(value ?? "").replace(/[&<>"']/g, char => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" }[char]));
}
