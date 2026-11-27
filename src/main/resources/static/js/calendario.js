export function mount(root, context = {}) {
    const apiRequest = context.apiRequest || window.apiRequest;
    if (!root || !apiRequest) return () => {};
    const controller = new AbortController();
    const signal = controller.signal;
    const notice = root.querySelector("#notice");
    const modal = root.querySelector("#calendar-modal");
    let cursor = monthCursor(todayLima());
    let events = [];
    let appointments = [];
    let deadlines = [];
    let calendarData = {};
    let selectedDate = todayLima();
    let editing = null;
    let modality = "TODAS";
    let status = "TODOS";
    let teacherId = "";
    let calendarLoaded = false;
    let teachers = [];
    let bookingIdentity = null;
    let bookingStudents = [];
    let bookingTeachers = [];
    let appointmentMode = false;

    function alert(message, error = false) {
        notice.textContent = message;
        notice.className = `alert ${error ? "alert-error" : "alert-success"}`;
        notice.hidden = false;
        clearTimeout(alert.timer);
        alert.timer = setTimeout(() => { notice.hidden = true; }, 5000);
    }

    async function load() {
        const first = new Date(Date.UTC(cursor.getUTCFullYear(), cursor.getUTCMonth(), 1, 12));
        const last = new Date(Date.UTC(cursor.getUTCFullYear(), cursor.getUTCMonth() + 1, 0, 12));
        const from = addDays(dateText(first), -((first.getDay() + 6) % 7));
        const to = addDays(dateText(last), 6 - ((last.getDay() + 6) % 7));
        const query = new URLSearchParams({ desde: from, hasta: to });
        if (modality !== "TODAS") query.set("modalidad", modality);
        if (status !== "TODOS") query.set("estado", status);
        if (teacherId) query.set("docenteId", teacherId);
        calendarData = await apiRequest(`/api/calendario?${query}`, { signal });
        if (!calendarData || !Array.isArray(calendarData.citas)
                || !Array.isArray(calendarData.eventos) || !Array.isArray(calendarData.plazos)) {
            throw new Error("La respuesta del calendario no tiene el formato esperado.");
        }
        appointments = calendarData.citas;
        events = calendarData.eventos;
        deadlines = calendarData.plazos;
        calendarLoaded = true;
        root.querySelector("#month-label").textContent =
            new Intl.DateTimeFormat("es-PE", { month: "long", year: "numeric", timeZone: "UTC" }).format(cursor);
        render();
        renderSidebar();
    }

    function render() {
        const grid = root.querySelector("#cal-grid");
        grid.replaceChildren();
        for (const label of ["Lun", "Mar", "Mié", "Jue", "Vie", "Sáb", "Dom"]) {
            const day = document.createElement("div");
            day.className = "cal-dow";
            day.textContent = label;
            grid.append(day);
        }
        const first = new Date(Date.UTC(cursor.getUTCFullYear(), cursor.getUTCMonth(), 1, 12));
        const start = addDays(dateText(first), -((first.getDay() + 6) % 7));
        const today = todayLima();
        for (let index = 0; index < 42; index++) {
            const value = addDays(start, index);
            const cell = document.createElement("button");
            cell.type = "button";
            cell.className = `cal-day ${value.slice(0, 7) === dateText(first).slice(0, 7) ? "" : "other"} ${value === today ? "today" : ""}`;
            const dayAppointments = appointments.filter(item => item.fecha === value);
            const dayEvents = events.filter(item => eventOnDate(item, value));
            const dayDeadlines = deadlines.filter(item => item.fechaLimite === value);
            const details = [
                ...dayAppointments.map(item => `${item.horaInicio.slice(0, 5)} ${item.estudiante}`),
                ...dayEvents.map(item => item.titulo),
                ...dayDeadlines.map(item => `Plazo: ${item.titulo}`)
            ];
            cell.setAttribute("aria-label", `${dateLabel(value)}${details.length ? `: ${details.join("; ")}` : ""}`);
            cell.innerHTML = `<span class="dnum">${Number(value.slice(8, 10))}</span>
                <span class="cal-day-items">${dayAppointments.slice(0, 2).map(item =>
                    `<span class="cal-item appt">${item.horaInicio.slice(0, 5)} · ${escapeText(item.estudiante)}</span>`).join("")}
                ${dayAppointments.length > 2 ? `<span class="cal-item appt">+${dayAppointments.length - 2} citas</span>` : ""}
                ${dayEvents.slice(0, 2).map(item => `<span class="cal-item event" data-event-id="${escapeText(item.id)}">${escapeText(item.titulo)}</span>`).join("")}
                ${dayDeadlines.slice(0, 1).map(item => `<span class="cal-item deadline">${escapeText(item.titulo)}</span>`).join("")}
                ${dayDeadlines.length > 1 ? `<span class="cal-item deadline">+${dayDeadlines.length - 1} plazos</span>` : ""}</span>`;
            cell.addEventListener("click", () => openDay(value), { signal });
            grid.append(cell);
        }
        window.TalmoMotion?.enter(root);
    }

    function renderSidebar() {
        const todayItems = calendarData.hoy || [];
        const todayBox = root.querySelector("#today-items");
        todayBox.replaceChildren();
        if (!todayItems.length) todayBox.textContent = "Sin eventos para hoy.";
        for (const item of todayItems) {
            const row = document.createElement("div");
            row.className = "small";
            row.textContent = `${item.todoElDia ? "" : `${item.inicio.slice(11, 16)} · `}${item.titulo}`;
            todayBox.append(row);
        }
        const list = root.querySelector("#upcoming-deadlines");
        list.replaceChildren();
        const upcoming = (calendarData.proximosPlazos || []).slice(0, 6);
        if (!upcoming.length) list.textContent = "No hay plazos próximos.";
        for (const item of upcoming) {
            const row = document.createElement("div");
            row.className = "small";
            row.textContent = `${item.inicio.slice(0, 10)} · ${item.titulo}`;
            list.append(row);
        }
    }

    function openDay(value) {
        selectedDate = value;
        const dayAppointments = appointments.filter(item => item.fecha === value);
        const dayEvents = events.filter(item => eventOnDate(item, value));
        const list = root.querySelector("#day-items");
        list.replaceChildren();
        if (!dayAppointments.length && !dayEvents.length) list.textContent = "Sin citas o eventos.";
        for (const item of dayAppointments) {
            const row = document.createElement("p");
            row.textContent = `${item.horaInicio.slice(0, 5)}-${item.horaFin.slice(0, 5)} · ${item.estudiante} · ${item.estado}`;
            list.append(row);
        }
        for (const item of dayEvents) {
            const row = document.createElement("p");
            row.textContent = `${item.todoElDia ? "Todo el día" : item.inicio.slice(11, 16)} · ${item.titulo}`;
            const edit = document.createElement("button");
            edit.type = "button";
            edit.className = "table-action";
            edit.textContent = "Editar";
            edit.addEventListener("click", () => openEvent(item), { signal });
            row.append(" ", edit);
            list.append(row);
        }
        root.querySelector("#day-title").textContent = dateLabel(value);
        root.querySelector("#day-modal").hidden = false;
    }

    function openEvent(item = null) {
        editing = item;
        appointmentMode = false;
        setModalMode();
        root.querySelector("#event-title").value = item?.titulo || "";
        root.querySelector("#event-description").value = item?.descripcion || "";
        root.querySelector("#event-start").value = item ? item.inicio.slice(0, 16) : `${selectedDate}T09:00`;
        root.querySelector("#event-end").value = item ? item.fin.slice(0, 16) : `${selectedDate}T10:00`;
        root.querySelector("#event-all-day").checked = item?.todoElDia || false;
        root.querySelector("#event-visibility").value = item?.visibilidad || "INSTITUCIONAL";
        root.querySelector("#event-delete").hidden = !item;
        root.querySelector("#event-modal-title").textContent = item ? "Editar evento" : "Nuevo evento";
        modal.hidden = false;
    }

    async function openAppointment() {
        try {
            if (!bookingIdentity) await loadBookingOptions();
            if (bookingIdentity.roles.includes("ROLE_DIRECTOR")) {
                alert("Tu rol puede consultar el calendario, pero no agendar citas.", true);
                return;
            }
            editing = null;
            appointmentMode = true;
            setModalMode();
            root.querySelector("#booking-date").value = selectedDate;
            modal.hidden = false;
            renderBookingOptions();
            await loadBookingSlots();
        } catch (error) { alert(error.message, true); }
    }

    function setModalMode() {
        root.querySelector("#event-form").hidden = appointmentMode;
        root.querySelector("#appointment-form").hidden = !appointmentMode;
        root.querySelector("#choose-event").classList.toggle("active", !appointmentMode);
        root.querySelector("#choose-appointment").classList.toggle("active", appointmentMode);
        root.querySelector("#choose-appointment").hidden = bookingIdentity?.roles?.includes("ROLE_DIRECTOR") || false;
        root.querySelector("#event-modal-title").textContent = appointmentMode ? "Nueva cita" : editing ? "Editar evento" : "Nuevo evento";
    }

    async function loadBookingOptions() {
        bookingIdentity = await apiRequest("/auth/me", { signal });
        const canBook = !bookingIdentity.roles.includes("ROLE_DIRECTOR");
        root.querySelector("#choose-appointment").hidden = !canBook;
        root.querySelector("#day-new-appointment").hidden = !canBook;
        const guardian = bookingIdentity.roles.includes("ROLE_APODERADO");
        [bookingStudents, bookingTeachers] = await Promise.all([
            apiRequest(guardian ? "/mis-estudiantes" : "/relaciones", { signal }),
            apiRequest("/docentes", { signal })
        ]);
    }

    function renderBookingOptions() {
        const student = root.querySelector("#booking-student");
        const teacher = root.querySelector("#booking-teacher");
        student.replaceChildren();
        teacher.replaceChildren();
        for (const item of bookingStudents.filter(entry => entry.canBook)) {
            const option = document.createElement("option");
            option.value = item.relationId;
            option.textContent = `${item.student} · ${item.grade}`;
            student.append(option);
        }
        for (const item of bookingTeachers) {
            const option = document.createElement("option");
            option.value = item.id;
            option.textContent = item.name;
            teacher.append(option);
        }
        if (bookingIdentity.teacherId) teacher.value = String(bookingIdentity.teacherId);
        if (!student.options.length || !teacher.options.length) {
            throw new Error("No hay estudiantes o docentes disponibles para agendar.");
        }
    }

    async function loadBookingSlots() {
        const slotSelect = root.querySelector("#booking-time");
        slotSelect.replaceChildren();
        const query = new URLSearchParams({
            docenteId: root.querySelector("#booking-teacher").value,
            fecha: root.querySelector("#booking-date").value,
            relacionId: root.querySelector("#booking-student").value
        });
        const slots = await apiRequest(`/disponibilidades?${query}`, { signal });
        for (const slot of slots) {
            const option = document.createElement("option");
            option.value = slot.startTime;
            option.textContent = `${slot.startTime.slice(0, 5)}-${slot.endTime.slice(0, 5)}`;
            slotSelect.append(option);
        }
        if (!slots.length) {
            const option = document.createElement("option");
            option.value = "";
            option.textContent = "Sin horarios disponibles";
            slotSelect.append(option);
        }
    }

    async function submitAppointment(event) {
        event.preventDefault();
        try {
            await apiRequest("/citas", {
                method: "POST",
                signal,
                body: JSON.stringify({
                    studentGuardianRelationId: Number(root.querySelector("#booking-student").value),
                    teacherId: Number(root.querySelector("#booking-teacher").value),
                    date: root.querySelector("#booking-date").value,
                    startTime: root.querySelector("#booking-time").value,
                    modality: root.querySelector("#booking-modality").value,
                    reason: root.querySelector("#booking-reason").value.trim(),
                    comment: null
                })
            });
            modal.hidden = true;
            alert("Cita agendada.");
            await load();
        } catch (error) { alert(error.message, true); }
    }

    async function saveEvent(event) {
        event.preventDefault();
        const body = {
            titulo: root.querySelector("#event-title").value.trim(),
            descripcion: root.querySelector("#event-description").value.trim() || null,
            inicio: `${root.querySelector("#event-start").value}:00-05:00`,
            fin: `${root.querySelector("#event-end").value}:00-05:00`,
            todoElDia: root.querySelector("#event-all-day").checked,
            visibilidad: root.querySelector("#event-visibility").value,
            version: editing?.version || null
        };
        try {
            await apiRequest(editing ? `/api/calendario/eventos/${editing.id}` : "/api/calendario/eventos", {
                method: editing ? "PATCH" : "POST", signal, body: JSON.stringify(body)
            });
            modal.hidden = true;
            alert(editing ? "Evento actualizado." : "Evento creado.");
            await load();
        } catch (error) {
            alert(error.message, true);
        }
    }

    root.querySelector("#month-prev").addEventListener("click", () => changeMonth(-1), { signal });
    root.querySelector("#month-next").addEventListener("click", () => changeMonth(1), { signal });
    root.querySelector("#month-today").addEventListener("click", () => {
        cursor = monthCursor(todayLima());
        load().catch(showError);
    }, { signal });
    root.querySelector("#calendar-filters").addEventListener("change", event => {
        if (event.target.id === "filter-modality") modality = event.target.value;
        if (event.target.id === "filter-status") status = event.target.value;
        if (event.target.id === "filter-modality" || event.target.id === "filter-status") {
            load().catch(showError);
        }
    }, { signal });
    const teacherPicker = root.querySelector("#filter-teacher-picker");
    const teacherSearch = root.querySelector("#filter-teacher-search");
    const teacherOptions = root.querySelector("#filter-teacher-options");
    const calendarCard = root.querySelector(".calendar-layout > section.card");
    teacherSearch.addEventListener("input", () => renderTeacherOptions(teacherSearch.value), { signal });
    teacherPicker.addEventListener("toggle", () => {
        calendarCard.classList.toggle("teacher-picker-open", teacherPicker.open);
    }, { signal });
    teacherOptions.addEventListener("click", event => {
        const option = event.target.closest("[data-teacher-id]");
        if (!option) return;
        teacherId = option.dataset.teacherId;
        root.querySelector("#filter-teacher-summary").textContent =
            teachers.find(teacher => String(teacher.id) === teacherId)?.nombre || "Todos";
        teacherSearch.value = "";
        teacherPicker.open = false;
        renderTeacherOptions();
        load().catch(showError);
    }, { signal });
    document.addEventListener("click", event => {
        if (!teacherPicker.contains(event.target)) teacherPicker.open = false;
    }, { signal });
    teacherPicker.addEventListener("keydown", event => {
        if (event.key === "Escape") {
            teacherPicker.open = false;
            root.querySelector("#filter-teacher-summary").focus();
        }
    }, { signal });
    root.querySelector("#new-event").addEventListener("click", () => openEvent(), { signal });
    root.querySelector("#event-form").addEventListener("submit", saveEvent, { signal });
    root.querySelector("#event-close").addEventListener("click", () => { modal.hidden = true; }, { signal });
    root.querySelector("#event-close-footer").addEventListener("click", () => { modal.hidden = true; }, { signal });
    root.querySelector("#event-delete").addEventListener("click", async () => {
        if (!editing || !window.confirm("¿Eliminar este evento?")) return;
        try {
            await apiRequest(`/api/calendario/eventos/${editing.id}`, {
                method: "DELETE", signal, headers: { "If-Match": editing.version }
            });
            const eventChip = Array.from(root.querySelectorAll(".cal-item.event[data-event-id]"))
                .find(element => element.dataset.eventId === String(editing.id));
            await window.TalmoMotion?.remove(eventChip);
            modal.hidden = true;
            alert("Evento eliminado.");
            await load();
        } catch (error) { alert(error.message, true); }
    }, { signal });
    root.querySelector("#day-close").addEventListener("click", () => { root.querySelector("#day-modal").hidden = true; }, { signal });
    root.querySelector("#day-new-event").addEventListener("click", () => {
        root.querySelector("#day-modal").hidden = true;
        openEvent();
    }, { signal });
    root.querySelector("#day-new-appointment").addEventListener("click", () => {
        root.querySelector("#day-modal").hidden = true;
        openAppointment();
    }, { signal });
    root.querySelector("#choose-event").addEventListener("click", () => { appointmentMode = false; setModalMode(); }, { signal });
    root.querySelector("#choose-appointment").addEventListener("click", openAppointment, { signal });
    root.querySelector("#booking-teacher").addEventListener("change", () => loadBookingSlots().catch(showError), { signal });
    root.querySelector("#booking-student").addEventListener("change", () => loadBookingSlots().catch(showError), { signal });
    root.querySelector("#booking-date").addEventListener("change", () => loadBookingSlots().catch(showError), { signal });
    root.querySelector("#appointment-form").addEventListener("submit", submitAppointment, { signal });
    root.querySelector("#appointment-cancel").addEventListener("click", () => { modal.hidden = true; }, { signal });
    modal.addEventListener("click", event => { if (event.target === modal) modal.hidden = true; }, { signal });

    async function loadTeachers() {
        teachers = await apiRequest("/api/calendario/docentes", { signal });
        renderTeacherOptions();
    }

    function renderTeacherOptions(query = "") {
        const normalized = normalizeText(query);
        const matches = teachers.filter(teacher => normalizeText(teacher.nombre).includes(normalized));
        teacherOptions.replaceChildren();
        const options = [{ id: "", nombre: "Todos" }, ...matches];
        if (!matches.length && normalized) {
            const empty = document.createElement("p");
            empty.className = "calendar-teacher-empty";
            empty.textContent = "No se encontraron docentes.";
            teacherOptions.append(empty);
            return;
        }
        for (const teacher of options) {
            const option = document.createElement("button");
            option.type = "button";
            option.className = "calendar-teacher-option";
            option.dataset.teacherId = String(teacher.id);
            option.setAttribute("aria-pressed", String(String(teacher.id) === teacherId));
            option.textContent = teacher.nombre;
            teacherOptions.append(option);
        }
    }

    function changeMonth(delta) {
        cursor = new Date(Date.UTC(cursor.getUTCFullYear(), cursor.getUTCMonth() + delta, 1, 12));
        load().catch(showError);
    }
    function showError(error) {
        if (signal.aborted) return;
        if (calendarLoaded) {
            alert(error.message || "No se pudo cargar el calendario.", true);
            return;
        }
        const grid = root.querySelector("#cal-grid");
        grid.replaceChildren();
        const failure = document.createElement("p");
        failure.className = "resumen-placeholder";
        failure.setAttribute("role", "alert");
        failure.textContent = `No se pudo cargar el calendario: ${error.message || "Error desconocido."}`;
        grid.append(failure, createRetryButton());
        root.querySelector("#today-items").textContent = "Información no disponible.";
        root.querySelector("#upcoming-deadlines").textContent = "Información no disponible.";
        notice.replaceChildren(document.createTextNode("El calendario no pudo actualizarse. "), createRetryButton());
        notice.className = "alert alert-error";
        notice.hidden = false;
        root.querySelector("#month-label").textContent =
            new Intl.DateTimeFormat("es-PE", { month: "long", year: "numeric", timeZone: "UTC" }).format(cursor);
    }
    function createRetryButton() {
        const retry = document.createElement("button");
        retry.type = "button";
        retry.className = "btn btn--ghost btn--sm";
        retry.textContent = "Reintentar";
        retry.addEventListener("click", () => {
            (teachers.length ? load() : loadTeachers().then(load)).catch(showError);
        }, { signal });
        return retry;
    }
    loadTeachers().then(load).catch(showError);
    return () => {
        controller.abort();
        clearTimeout(alert.timer);
        window.TalmoMotion?.destroy(root);
    };
}

function todayLima() {
    const parts = new Intl.DateTimeFormat("en-CA", { timeZone: "America/Lima", year: "numeric", month: "2-digit", day: "2-digit" }).formatToParts(new Date());
    return `${parts.find(part => part.type === "year").value}-${parts.find(part => part.type === "month").value}-${parts.find(part => part.type === "day").value}`;
}
function dateText(date) {
    return `${date.getUTCFullYear()}-${String(date.getUTCMonth() + 1).padStart(2, "0")}-${String(date.getUTCDate()).padStart(2, "0")}`;
}
function monthCursor(value) {
    const [year, month] = value.split("-").map(Number);
    return new Date(Date.UTC(year, month - 1, 1, 12));
}
function addDays(value, days) {
    const date = new Date(`${value}T12:00:00Z`);
    date.setUTCDate(date.getUTCDate() + days);
    return dateText(date);
}
function dateLabel(value) {
    return new Intl.DateTimeFormat("es-PE", {
        weekday: "long", day: "numeric", month: "long", year: "numeric", timeZone: "UTC"
    })
        .format(new Date(`${value}T12:00:00Z`));
}
function normalizeText(value) {
    return String(value ?? "").normalize("NFD").replace(/[\u0300-\u036f]/g, "").toLowerCase().trim();
}
function eventOnDate(event, value) {
    const dayStart = Date.parse(`${value}T00:00:00-05:00`);
    const nextDay = Date.parse(`${addDays(value, 1)}T00:00:00-05:00`);
    return Date.parse(event.inicio) < nextDay && Date.parse(event.fin) > dayStart;
}
function escapeText(value) {
    return String(value ?? "").replace(/[&<>"']/g, char => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" }[char]));
}
