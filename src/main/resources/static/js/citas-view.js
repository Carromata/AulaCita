export function mount(root, context = {}) {
    const apiRequest = context.apiRequest || window.apiRequest;
    if (!root || !apiRequest) return () => {};
    const controller = new AbortController();
    const { signal } = controller;
    const notice = root.querySelector("#citas-view-notice");
    const modal = root.querySelector("#citas-view-modal");
    let page = 0;
    let totalPages = 0;
    let noticeTimer = null;
    let debounceTimer = null;
    let identity = null;
    let students = [];
    let teachers = [];
    let current = null;

    function showNotice(message, error = false) {
        notice.textContent = message;
        notice.className = `alert ${error ? "alert-error" : "alert-success"}`;
        notice.hidden = false;
        clearTimeout(noticeTimer);
        noticeTimer = setTimeout(() => { notice.hidden = true; }, 5000);
    }

    function filters() {
        return {
            busqueda: root.querySelector("#citas-search").value.trim(),
            fechaDesde: root.querySelector("#citas-from").value,
            fechaHasta: root.querySelector("#citas-to").value,
            estado: root.querySelector("#citas-status").value,
            modalidad: root.querySelector("#citas-modality").value,
            docenteId: root.querySelector("#citas-teacher-filter").value
        };
    }

    async function load() {
        const query = new URLSearchParams({ page: String(page), size: "20" });
        for (const [key, value] of Object.entries(filters())) if (value) query.set(key, value);
        const result = await apiRequest(`/api/citas?${query}`, { signal });
        totalPages = result.totalPages;
        render(result.items);
        root.querySelector("#citas-page-label").textContent =
            `${result.totalElements} citas · Página ${result.totalPages ? page + 1 : 0} de ${result.totalPages}`;
        root.querySelector("#citas-prev").disabled = page <= 0;
        root.querySelector("#citas-next").disabled = page + 1 >= totalPages;
        window.TalmoMotion?.enter(root.querySelector(".citas-server-view"));
    }

    function render(items) {
        const body = root.querySelector("#citas-table-body");
        body.replaceChildren();
        if (!items.length) {
            const row = body.insertRow();
            const cell = row.insertCell();
            cell.colSpan = 7;
            cell.textContent = "No hay citas que coincidan con los filtros.";
            return;
        }
        for (const item of items) {
            const row = body.insertRow();
            row.dataset.appointmentId = String(item.id);
            for (const value of [
                item.code,
                item.date,
                `${item.startTime.slice(0, 5)}–${item.endTime.slice(0, 5)}`,
                item.student,
                item.teacher,
                item.modality === "VIRTUAL" ? "Virtual" : "Presencial",
                item.status
            ]) row.insertCell().textContent = value || "—";
            row.className = "citas-clickable-row";
            row.tabIndex = 0;
            row.setAttribute("role", "button");
            row.setAttribute("aria-label", `Ver cita ${item.code}`);
            row.addEventListener("click", () => openDetail(item.id), { signal });
            row.addEventListener("keydown", event => {
                if (event.key === "Enter" || event.key === " ") {
                    event.preventDefault();
                    openDetail(item.id);
                }
            }, { signal });
        }
    }

    async function loadOptions() {
        if (identity) return;
        identity = await apiRequest("/auth/me", { signal });
        const guardian = identity.roles.includes("ROLE_APODERADO");
        [students, teachers] = await Promise.all([
            apiRequest(guardian ? "/mis-estudiantes" : "/relaciones", { signal }),
            apiRequest("/docentes", { signal })
        ]);
        const filter = root.querySelector("#citas-teacher-filter");
        for (const item of teachers) addOption(filter, item.id, item.name);
        for (const item of students.filter(value => value.canBook)) {
            addOption(root.querySelector("#new-student"), item.relationId, `${item.student} · ${item.grade}`);
        }
        for (const item of teachers) addOption(root.querySelector("#new-teacher"), item.id, item.name);
        if (identity.teacherId) {
            root.querySelector("#new-teacher").value = String(identity.teacherId);
            root.querySelector("#new-teacher").disabled = true;
        }
    }

    function addOption(select, value, text) {
        const option = document.createElement("option");
        option.value = value;
        option.textContent = text;
        select.append(option);
    }

    async function loadSlots() {
        const relationId = root.querySelector("#new-student").value;
        const teacherId = root.querySelector("#new-teacher").value;
        const date = root.querySelector("#new-date").value;
        const slots = root.querySelector("#new-slot");
        slots.replaceChildren();
        if (!relationId || !teacherId || !date) return;
        const query = new URLSearchParams({ docenteId: teacherId, fecha: date, relacionId });
        const spaceId = root.querySelector("#new-space-id").value;
        if (spaceId && root.querySelector("#new-modality").value === "PRESENCIAL") {
            query.set("espacioId", spaceId);
        }
        const available = await apiRequest(`/disponibilidades?${query}`, { signal });
        for (const item of available) addOption(slots, item.startTime, `${item.startTime.slice(0, 5)}–${item.endTime.slice(0, 5)}`);
        if (!available.length) addOption(slots, "", "Sin horarios disponibles");
    }

    async function openCreate() {
        try {
            await loadOptions();
            root.querySelector("#appointment-create-form").reset();
            root.querySelector("#new-date").min = new Intl.DateTimeFormat("en-CA", { timeZone: "America/Lima" }).format(new Date());
            const query = new URLSearchParams(window.location.search);
            const preferredTeacher = query.get("docenteId") || identity.teacherId;
            if (preferredTeacher && teachers.some(item => String(item.id) === String(preferredTeacher))) {
                root.querySelector("#new-teacher").value = String(preferredTeacher);
            }
            const spaceId = query.get("espacioId");
            const spaceHint = root.querySelector("#appointment-space-prefill");
            if (spaceId) {
                const space = await apiRequest(`/api/mapa-2d/espacios/${encodeURIComponent(spaceId)}`);
                root.querySelector("#new-space-id").value = String(space.id);
                spaceHint.textContent = `Espacio seleccionado: ${space.nombre} · ${space.pabellon} · Piso ${space.pisoNumero}. Se comprobará la disponibilidad del espacio y del docente.`;
                spaceHint.hidden = false;
            } else {
                root.querySelector("#new-space-id").value = "";
                spaceHint.hidden = true;
                spaceHint.textContent = "";
            }
            modal.dataset.mode = "create";
            root.querySelector("#citas-detail-panel").hidden = true;
            root.querySelector("#appointment-create-form").hidden = false;
            root.querySelector("#citas-modal-title").textContent = "Nueva cita";
            modal.hidden = false;
        } catch (error) { showNotice(error.message, true); }
    }

    async function openDetail(id) {
        try {
            const detail = await apiRequest(`/api/citas/${id}`, { signal });
            current = detail.appointment;
            modal.dataset.mode = "detail";
            root.querySelector("#appointment-create-form").hidden = true;
            root.querySelector("#citas-detail-panel").hidden = false;
            root.querySelector("#detail-readonly").hidden = false;
            root.querySelector("#appointment-edit-form").hidden = true;
            root.querySelector("#cancel-reason").value = "";
            root.querySelector("#citas-modal-title").textContent = `${current.code} · ${current.student}`;
            root.querySelector("#detail-information").textContent =
                `${current.date} ${current.startTime.slice(0, 5)}–${current.endTime.slice(0, 5)} · ${current.teacher} · ${detail.room || "Sin espacio asignado"} · ${current.modality} · ${current.status}`;
            root.querySelector("#edit-reason").value = current.reason;
            root.querySelector("#edit-comment").value = detail.comment || "";
            root.querySelector("#detail-cancellation-reason").textContent = detail.cancellationReason
                ? `Motivo de cancelación: ${detail.cancellationReason}` : "";
            renderHistory(detail.history || []);
            const active = ["Pendiente", "Confirmada"].includes(current.status);
            root.querySelector("#edit-appointment-button").hidden = !active;
            root.querySelector("#cancel-appointment-button").hidden = !active;
            renderStateOptions(current.status);
            modal.hidden = false;
        } catch (error) { showNotice(error.message, true); }
    }

    function renderHistory(history) {
        const list = root.querySelector("#detail-history");
        list.replaceChildren();
        if (!history.length) list.textContent = "Sin movimientos registrados.";
        for (const entry of history) {
            const item = document.createElement("li");
            item.textContent = `${entry.occurredAt} · ${entry.event}${entry.detail ? ` — ${entry.detail}` : ""}`;
            list.append(item);
        }
    }

    function renderStateOptions(status) {
        const select = root.querySelector("#detail-state");
        select.replaceChildren();
        const next = { Pendiente: "Confirmada", Confirmada: "En atención", "En atención": "Completada" }[status];
        select.disabled = !next || identity?.roles?.includes("ROLE_APODERADO");
        root.querySelector("#detail-state-submit").disabled = select.disabled;
        if (next) addOption(select, next, next);
    }

    async function submitCreate(event) {
        event.preventDefault();
        const form = event.currentTarget;
        if (!form.reportValidity()) return;
        const payload = {
            studentGuardianRelationId: Number(root.querySelector("#new-student").value),
            teacherId: Number(root.querySelector("#new-teacher").value),
            spaceId: root.querySelector("#new-modality").value === "PRESENCIAL"
                && root.querySelector("#new-space-id").value
                ? Number(root.querySelector("#new-space-id").value) : null,
            date: root.querySelector("#new-date").value,
            startTime: root.querySelector("#new-slot").value,
            modality: root.querySelector("#new-modality").value,
            reason: root.querySelector("#new-reason").value.trim(),
            comment: root.querySelector("#new-comment").value.trim() || null
        };
        try {
            await apiRequest("/api/citas", { method: "POST", signal, body: JSON.stringify(payload) });
            modal.hidden = true;
            showNotice("Cita creada correctamente.");
            page = 0;
            await load();
        } catch (error) { showNotice(error.message, true); }
    }

    async function saveEdit(event) {
        event.preventDefault();
        if (!current) return;
        try {
            await apiRequest(`/api/citas/${current.id}`, {
                method: "PATCH", signal,
                body: JSON.stringify({
                    reason: root.querySelector("#edit-reason").value.trim(),
                    comment: root.querySelector("#edit-comment").value.trim() || null,
                    version: current.version
                })
            });
            modal.hidden = true;
            showNotice("Cita actualizada.");
            await load();
        } catch (error) { showNotice(error.message, true); }
    }

    async function cancelAppointment() {
        if (!current) return;
        const reason = root.querySelector("#cancel-reason").value.trim();
        if (!reason) {
            root.querySelector("#cancel-reason").focus();
            return;
        }
        try {
            await apiRequest(`/api/citas/${current.id}/cancelaciones`, {
                method: "POST", signal,
                body: JSON.stringify({ reason, version: current.version })
            });
            const appointmentRow = Array.from(body.querySelectorAll("tr[data-appointment-id]"))
                .find(row => row.dataset.appointmentId === String(current.id));
            await window.TalmoMotion?.remove(appointmentRow);
            modal.hidden = true;
            showNotice("Cita cancelada.");
            await load();
        } catch (error) { showNotice(error.message, true); }
    }

    async function changeStatus() {
        if (!current) return;
        try {
            await apiRequest(`/api/citas/${current.id}/estado`, {
                method: "PATCH", signal,
                body: JSON.stringify({
                    estado: root.querySelector("#detail-state").value,
                    observacion: null,
                    version: current.version
                })
            });
            modal.hidden = true;
            showNotice("Estado de cita actualizado.");
            await load();
        } catch (error) { showNotice(error.message, true); }
    }

    const queueLoad = () => {
        clearTimeout(debounceTimer);
        debounceTimer = setTimeout(() => { page = 0; load().catch(error => showNotice(error.message, true)); }, 250);
    };
    for (const id of ["#citas-search", "#citas-from", "#citas-to", "#citas-status", "#citas-modality", "#citas-teacher-filter"]) {
        root.querySelector(id).addEventListener("input", queueLoad, { signal });
        root.querySelector(id).addEventListener("change", queueLoad, { signal });
    }
    root.querySelector("#citas-prev").addEventListener("click", () => { page--; load().catch(error => showNotice(error.message, true)); }, { signal });
    root.querySelector("#citas-next").addEventListener("click", () => { page++; load().catch(error => showNotice(error.message, true)); }, { signal });
    root.querySelector("#citas-reload").addEventListener("click", () => load().catch(error => showNotice(error.message, true)), { signal });
    root.querySelector("#citas-new").addEventListener("click", openCreate, { signal });
    root.querySelector("#appointment-create-form").addEventListener("submit", submitCreate, { signal });
    root.querySelector("#appointment-edit-form").addEventListener("submit", saveEdit, { signal });
    root.querySelector("#new-student").addEventListener("change", () => loadSlots().catch(error => showNotice(error.message, true)), { signal });
    root.querySelector("#new-teacher").addEventListener("change", () => loadSlots().catch(error => showNotice(error.message, true)), { signal });
    root.querySelector("#new-date").addEventListener("change", () => loadSlots().catch(error => showNotice(error.message, true)), { signal });
    root.querySelector("#new-modality").addEventListener("change", () => loadSlots().catch(error => showNotice(error.message, true)), { signal });
    root.querySelector("#detail-state-submit").addEventListener("click", changeStatus, { signal });
    root.querySelector("#cancel-appointment-button").addEventListener("click", cancelAppointment, { signal });
    root.querySelector("#edit-appointment-button").addEventListener("click", () => {
        root.querySelector("#detail-readonly").hidden = true;
        root.querySelector("#appointment-edit-form").hidden = false;
    }, { signal });
    root.querySelector("#citas-modal-close").addEventListener("click", () => { modal.hidden = true; }, { signal });
    root.querySelector("#citas-modal-cancel").addEventListener("click", () => { modal.hidden = true; }, { signal });
    modal.addEventListener("click", event => { if (event.target === modal) modal.hidden = true; }, { signal });

    loadOptions().then(async () => {
        await load();
        if (new URLSearchParams(window.location.search).has("espacioId")) await openCreate();
    }).catch(error => showNotice(error.message, true));
    return () => {
        controller.abort();
        clearTimeout(noticeTimer);
        clearTimeout(debounceTimer);
        window.TalmoMotion?.destroy(root);
    };
}
