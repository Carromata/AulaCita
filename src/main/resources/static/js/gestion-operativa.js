export function mount(root, context = {}) {
    const apiRequest = context.apiRequest || window.apiRequest;
    if (!root || !apiRequest) return () => {};
    const controller = new AbortController();
    const { signal } = controller;
    const notice = root.querySelector("#operational-notice");
    const modal = root.querySelector("#operational-modal");
    const dayNames = ["", "Lunes", "Martes", "Miércoles", "Jueves", "Viernes", "Sábado", "Domingo"];
    let mode = "space";
    let editing = null;
    let noticeTimer = null;

    function showNotice(message, error = false) {
        notice.textContent = message;
        notice.className = `alert ${error ? "alert-error" : "alert-success"}`;
        notice.hidden = false;
        clearTimeout(noticeTimer);
        noticeTimer = setTimeout(() => { notice.hidden = true; }, 5000);
    }

    async function loadSpaces() {
        const spaces = await apiRequest("/api/gestion/espacios", { signal });
        const body = root.querySelector("#spaces-body");
        body.replaceChildren();
        if (!spaces.length) return emptyRow(body, 7);
        for (const space of spaces) {
            const row = body.insertRow();
            [space.nombre, space.pabellon, space.piso, space.tipo,
                space.capacidad ?? "—", `${space.estadoOperativo} · ${space.activo ? "Activo" : "Inactivo"}`]
                .forEach(value => row.insertCell().textContent = value);
            const actions = row.insertCell();
            action(actions, "Editar", () => openSpace(space));
            action(actions, space.activo ? "Desactivar" : "Activar", async () => {
                if (space.activo) {
                    await apiRequest(`/api/gestion/espacios/${space.id}`, {
                        method: "DELETE", signal, headers: { "If-Match": space.version }
                    });
                } else {
                    await apiRequest(`/api/gestion/espacios/${space.id}`, {
                        method: "PATCH", signal, body: JSON.stringify({ ...space, activo: true, estadoOperativo: "OPERATIVO" })
                    });
                }
                showNotice("Estado del espacio actualizado.");
                await loadSpaces();
            });
        }
        window.TalmoMotion?.enter(body);
    }

    async function loadSchedules() {
        const schedules = await apiRequest("/api/gestion/horarios", { signal });
        const body = root.querySelector("#schedules-body");
        body.replaceChildren();
        if (!schedules.length) return emptyRow(body, 5);
        for (const schedule of schedules) {
            const row = body.insertRow();
            [schedule.nombre, dayNames[schedule.diaSemana],
                `${schedule.horaInicio.slice(0, 5)}–${schedule.horaFin.slice(0, 5)}`,
                schedule.activa ? "Activa" : "Inactiva"]
                .forEach(value => row.insertCell().textContent = value);
            const actions = row.insertCell();
            action(actions, "Editar", () => openSchedule(schedule));
            action(actions, schedule.activa ? "Desactivar" : "Activar", async () => {
                if (schedule.activa) {
                    await apiRequest(`/api/gestion/horarios/${schedule.id}`, {
                        method: "DELETE", signal, headers: { "If-Match": schedule.version }
                    });
                } else {
                    await apiRequest(`/api/gestion/horarios/${schedule.id}`, {
                        method: "PATCH", signal, body: JSON.stringify({ ...schedule, activa: true })
                    });
                }
                showNotice("Jornada actualizada.");
                await loadSchedules();
            });
        }
        window.TalmoMotion?.enter(body);
    }

    async function loadRules() {
        const rules = await apiRequest("/api/gestion/reglas", { signal });
        root.querySelector("#rule-duration").value = rules.duracionBaseMinutos;
        root.querySelector("#rule-advance").value = rules.anticipacionMinimaMinutos;
        root.querySelector("#rule-tolerance").value = rules.toleranciaMinutos;
        root.querySelector("#rule-version").value = rules.version;
    }

    function emptyRow(body, columns) {
        const row = body.insertRow();
        const cell = row.insertCell();
        cell.colSpan = columns;
        cell.textContent = "No hay registros.";
    }

    function action(parent, label, callback) {
        const button = document.createElement("button");
        button.type = "button";
        button.className = "table-action";
        button.textContent = label;
        button.addEventListener("click", async () => {
            button.disabled = true;
            try { await callback(); } catch (error) { showNotice(error.message, true); }
            finally { button.disabled = false; }
        }, { signal });
        parent.append(button);
    }

    function showTab(name) {
        for (const tab of root.querySelectorAll("[data-operational-tab]")) {
            const selected = tab.dataset.operationalTab === name;
            tab.classList.toggle("active", selected);
            tab.setAttribute("aria-selected", String(selected));
        }
        for (const panel of root.querySelectorAll("[data-operational-panel]")) {
            panel.hidden = panel.dataset.operationalPanel !== name;
        }
    }

    function openSpace(space = null) {
        mode = "space";
        editing = space;
        setFieldGroupDisabled("#space-fields", false);
        setFieldGroupDisabled("#schedule-fields", true);
        root.querySelector("#schedule-fields").hidden = true;
        root.querySelector("#space-fields").hidden = false;
        root.querySelector("#operational-modal-title").textContent = space ? "Editar espacio" : "Nuevo espacio";
        root.querySelector("#space-name").value = space?.nombre || "";
        root.querySelector("#space-building").value = space?.pabellon || "Principal";
        root.querySelector("#space-floor").value = space?.piso || "Planta 1";
        root.querySelector("#space-type").value = space?.tipo || "AULA";
        root.querySelector("#space-capacity").value = space?.capacidad ?? "";
        root.querySelector("#space-state").value = space?.estadoOperativo || "OPERATIVO";
        root.querySelector("#space-active").value = String(space?.activo ?? true);
        modal.hidden = false;
    }

    function openSchedule(schedule = null) {
        mode = "schedule";
        editing = schedule;
        setFieldGroupDisabled("#space-fields", true);
        setFieldGroupDisabled("#schedule-fields", false);
        root.querySelector("#space-fields").hidden = true;
        root.querySelector("#schedule-fields").hidden = false;
        root.querySelector("#operational-modal-title").textContent = schedule ? "Editar jornada" : "Nueva jornada";
        root.querySelector("#schedule-name").value = schedule?.nombre || "";
        root.querySelector("#schedule-day").value = String(schedule?.diaSemana || 1);
        root.querySelector("#schedule-start").value = schedule?.horaInicio?.slice(0, 5) || "08:00";
        root.querySelector("#schedule-end").value = schedule?.horaFin?.slice(0, 5) || "16:00";
        root.querySelector("#schedule-active").value = String(schedule?.activa ?? true);
        modal.hidden = false;
    }

    function setFieldGroupDisabled(selector, disabled) {
        root.querySelectorAll(`${selector} input, ${selector} select, ${selector} textarea`)
            .forEach(field => { field.disabled = disabled; });
    }

    async function saveModal(event) {
        event.preventDefault();
        const method = editing ? "PATCH" : "POST";
        let endpoint;
        let body;
        if (mode === "space") {
            endpoint = editing ? `/api/gestion/espacios/${editing.id}` : "/api/gestion/espacios";
            body = {
                nombre: root.querySelector("#space-name").value.trim(),
                pabellon: root.querySelector("#space-building").value.trim(),
                piso: root.querySelector("#space-floor").value.trim(),
                tipo: root.querySelector("#space-type").value,
                capacidad: root.querySelector("#space-capacity").value
                    ? Number(root.querySelector("#space-capacity").value) : null,
                estadoOperativo: root.querySelector("#space-state").value
            };
            if (editing) body = { ...body, activo: root.querySelector("#space-active").value === "true", version: editing.version };
        } else {
            endpoint = editing ? `/api/gestion/horarios/${editing.id}` : "/api/gestion/horarios";
            body = {
                nombre: root.querySelector("#schedule-name").value.trim(),
                diaSemana: Number(root.querySelector("#schedule-day").value),
                horaInicio: root.querySelector("#schedule-start").value,
                horaFin: root.querySelector("#schedule-end").value
            };
            if (editing) body = { ...body, activa: root.querySelector("#schedule-active").value === "true", version: editing.version };
        }
        try {
            await apiRequest(endpoint, { method, signal, body: JSON.stringify(body) });
            modal.hidden = true;
            showNotice(mode === "space" ? "Espacio guardado." : "Jornada guardada.");
            await (mode === "space" ? loadSpaces() : loadSchedules());
        } catch (error) { showNotice(error.message, true); }
    }

    root.querySelectorAll("[data-operational-tab]").forEach(tab => {
        tab.addEventListener("click", () => showTab(tab.dataset.operationalTab), { signal });
    });
    root.querySelector("#space-new").addEventListener("click", () => openSpace(), { signal });
    root.querySelector("#schedule-new").addEventListener("click", () => openSchedule(), { signal });
    root.querySelector("#operational-form").addEventListener("submit", saveModal, { signal });
    root.querySelector("#operational-modal-close").addEventListener("click", () => { modal.hidden = true; }, { signal });
    root.querySelector("#operational-modal-cancel").addEventListener("click", () => { modal.hidden = true; }, { signal });
    modal.addEventListener("click", event => { if (event.target === modal) modal.hidden = true; }, { signal });
    root.querySelector("#rules-form").addEventListener("submit", async event => {
        event.preventDefault();
        try {
            await apiRequest("/api/gestion/reglas", {
                method: "PUT", signal,
                body: JSON.stringify({
                    duracionBaseMinutos: Number(root.querySelector("#rule-duration").value),
                    anticipacionMinimaMinutos: Number(root.querySelector("#rule-advance").value),
                    toleranciaMinutos: Number(root.querySelector("#rule-tolerance").value),
                    version: root.querySelector("#rule-version").value
                })
            });
            showNotice("Reglas institucionales actualizadas.");
            await loadRules();
        } catch (error) { showNotice(error.message, true); }
    }, { signal });

    Promise.all([loadSpaces(), loadSchedules(), loadRules()])
        .catch(error => showNotice(error.message, true));
    return () => {
        controller.abort();
        clearTimeout(noticeTimer);
        window.TalmoMotion?.destroy(root);
    };
}
