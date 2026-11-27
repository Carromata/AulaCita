export function mount(root, context = {}) {
    const apiRequest = context.apiRequest || window.apiRequest;
    if (!root || !apiRequest) return () => {};
    const controller = new AbortController();
    const signal = controller.signal;
    const notice = root.querySelector("#notice");
    let data = { columnas: [], terminales: [], casos: [] };
    let tasks = [];
    let view = "board";
    let editingTask = null;

    function alert(message, error = false) {
        notice.textContent = message;
        notice.className = `alert ${error ? "alert-error" : "alert-success"}`;
        notice.hidden = false;
        clearTimeout(alert.timer);
        alert.timer = setTimeout(() => { notice.hidden = true; }, 5000);
    }

    async function loadStudents() {
        try {
            const students = await apiRequest("/api/seguimiento/casos/estudiantes", { signal });
            const select = root.querySelector("#case-student");
            select.replaceChildren();
            for (const student of students) {
                const option = document.createElement("option");
                option.value = student.id;
                option.textContent = student.nombre;
                select.append(option);
            }
            if (!students.length) alert("No hay estudiantes disponibles para crear un caso.", true);
        } catch (error) { alert(error.message, true); }
    }

    async function load() {
        data = await apiRequest("/api/seguimiento", { signal });
        if (!data || !Array.isArray(data.columnas) || !Array.isArray(data.terminales)
                || !Array.isArray(data.casos)) {
            throw new Error("La respuesta de seguimiento no tiene el formato esperado.");
        }
        render();
    }

    function render() {
        root.querySelectorAll("[data-view-panel]").forEach(panel => {
            panel.hidden = panel.dataset.viewPanel !== view;
        });
        root.querySelectorAll("[data-view]").forEach(button => button.classList.toggle("active", button.dataset.view === view));
        if (view === "board") renderBoard();
        if (view === "list") renderList();
        if (view === "cases") renderCases();
        if (view === "tasks") loadTasks().catch(showError);
        window.TalmoMotion?.enter(root);
    }

    function renderBoard() {
        const board = root.querySelector("#kanban");
        board.replaceChildren();
        for (const column of data.columnas) {
            const section = document.createElement("section");
            section.className = "kanban-col";
            section.dataset.status = column.codigo;
            section.innerHTML = `<div class="kanban-col-head"><h4>${escapeText(column.titulo)}</h4><span class="count">${column.total}</span></div>`;
            for (const appointment of column.items) section.append(appointmentCard(appointment));
            section.addEventListener("dragover", event => { event.preventDefault(); section.classList.add("drag-over"); }, { signal });
            section.addEventListener("dragleave", () => section.classList.remove("drag-over"), { signal });
            section.addEventListener("drop", event => {
                event.preventDefault();
                section.classList.remove("drag-over");
                const id = event.dataTransfer.getData("text/appointment-id");
                moveAppointment(id, column.codigo);
            }, { signal });
            board.append(section);
        }
        const terminal = root.querySelector("#terminal-list");
        terminal.replaceChildren();
        if (!data.terminales.length) terminal.textContent = "No hay citas canceladas o con inasistencia en el rango.";
        for (const item of data.terminales) {
            const row = document.createElement("li");
            row.textContent = `${item.fecha} ${item.horaInicio.slice(0, 5)} · ${item.estudiante} · ${item.estado}`;
            terminal.append(row);
        }
    }

    function appointmentCard(item) {
        const card = document.createElement("article");
        card.className = "task-card appointment-card";
        card.draggable = item.puedeCambiarEstado;
        card.classList.toggle("is-read-only", !item.puedeCambiarEstado);
        card.dataset.appointmentId = item.id;
        card.innerHTML = `<b>${escapeText(item.estudiante)}</b>
            <span class="small muted">${escapeText(item.docente)} · ${item.fecha}</span>
            <span class="mono small">${item.horaInicio.slice(0, 5)}-${item.horaFin.slice(0, 5)}</span>
            <span class="badge gray">${escapeText(item.modalidad)}</span>`;
        if (!item.puedeCambiarEstado) card.title = "Solo lectura para este perfil";
        card.addEventListener("dragstart", event => {
            event.dataTransfer.setData("text/appointment-id", item.id);
            card.classList.add("dragging");
        }, { signal });
        card.addEventListener("dragend", () => card.classList.remove("dragging"), { signal });
        return card;
    }

    async function moveAppointment(id, target) {
        const item = data.columnas.flatMap(column => column.items).find(cita => cita.id === id);
        if (!item || item.estadoKanban === target) return;
        try {
            await apiRequest(`/api/citas/${id}/estado`, {
                method: "PATCH", signal,
                body: JSON.stringify({ estado: target, observacion: null, version: item.version })
            });
            alert("Estado de la cita actualizado.");
            await load();
        } catch (error) { alert(error.message, true); }
    }

    function renderList() {
        const list = root.querySelector("#appointment-list");
        list.replaceChildren();
        for (const item of [...data.columnas.flatMap(column => column.items), ...data.terminales]) {
            const row = document.createElement("li");
            row.className = "followup-list-row";
            row.textContent = `${item.fecha} ${item.horaInicio.slice(0, 5)} · ${item.estudiante} · ${item.docente} · ${item.estado}`;
            list.append(row);
        }
    }

    function renderCases() {
        const list = root.querySelector("#case-list");
        list.replaceChildren();
        if (!data.casos.length) list.textContent = "No hay casos de seguimiento.";
        for (const item of data.casos) {
            const card = document.createElement("article");
            card.className = "card followup-case";
            card.innerHTML = `<div class="row between"><b>${escapeText(item.titulo)}</b><span class="badge gray">${escapeText(item.estado)}</span></div>
                <p class="small muted">${escapeText(item.estudiante)} · Responsable: ${escapeText(item.responsable)}</p>
                <p class="small">Plazo: ${item.fechaLimite || "Sin fecha"} · ${item.citaIds.length} cita(s) vinculada(s)</p>
                <div class="case-notes" data-notes></div>
                <form data-note-form class="row"><input aria-label="Nueva nota" name="texto" required maxlength="2000" placeholder="Agregar nota de seguimiento">
                    <select name="visibilidad" aria-label="Visibilidad de nota"><option value="RESPONSABLES">Responsables</option><option value="DIRECCION">Dirección</option></select>
                    <button class="btn btn--ghost btn--sm">Añadir nota</button></form>
                <div class="row"><button type="button" class="table-action" data-edit>Editar</button>
                    <button type="button" class="table-action" data-close>Cerrar caso</button></div>`;
            card.querySelector("[data-edit]").addEventListener("click", () => editCase(item), { signal });
            card.querySelector("[data-close]").addEventListener("click", () => closeCase(item), { signal });
            card.querySelector("[data-note-form]").addEventListener("submit", event => addNote(event, item), { signal });
            list.append(card);
            loadNotes(item.id, card.querySelector("[data-notes]"));
        }
    }

    async function loadNotes(caseId, container) {
        try {
            const notes = await apiRequest(`/api/seguimiento/casos/${caseId}/notas`, { signal });
            for (const note of notes) {
                const row = document.createElement("p");
                row.className = "small";
                row.textContent = `${note.autor} · ${note.visibilidad}: ${note.texto}`;
                container.append(row);
            }
        } catch (error) { if (!signal.aborted) alert(error.message, true); }
    }

    async function addNote(event, item) {
        event.preventDefault();
        const form = event.currentTarget;
        const values = new FormData(form);
        try {
            await apiRequest(`/api/seguimiento/casos/${item.id}/notas`, {
                method: "POST", signal,
                body: JSON.stringify({ texto: values.get("texto"), visibilidad: values.get("visibilidad") })
            });
            form.reset();
            renderCases();
        } catch (error) { alert(error.message, true); }
    }

    async function editCase(item) {
        const title = window.prompt("Título del caso", item.titulo);
        if (!title?.trim()) return;
        const dueDate = window.prompt("Fecha límite (AAAA-MM-DD) o vacío", item.fechaLimite || "");
        try {
            await apiRequest(`/api/seguimiento/casos/${item.id}`, {
                method: "PATCH", signal,
                body: JSON.stringify({
                    estudianteId: item.estudianteId, titulo: title.trim(),
                    fechaLimite: dueDate || null, citaIds: item.citaIds, version: item.version
                })
            });
            alert("Caso actualizado.");
            await load();
        } catch (error) { alert(error.message, true); }
    }

    async function closeCase(item) {
        if (!window.confirm(`¿Cerrar el caso "${item.titulo}"?`)) return;
        try {
            await apiRequest(`/api/seguimiento/casos/${item.id}/cierre`, {
                method: "POST", signal,
                body: JSON.stringify({ motivo: "Cierre desde Seguimiento", version: item.version })
            });
            alert("Caso cerrado.");
            await load();
        } catch (error) { alert(error.message, true); }
    }

    async function createCase(event) {
        event.preventDefault();
        const form = event.currentTarget;
        const values = new FormData(form);
        try {
            await apiRequest("/api/seguimiento/casos", {
                method: "POST", signal,
                body: JSON.stringify({
                    estudianteId: Number(values.get("estudianteId")),
                    titulo: values.get("titulo"), fechaLimite: values.get("fechaLimite") || null,
                    citaIds: []
                })
            });
            form.reset();
            root.querySelector("#case-modal").hidden = true;
            alert("Caso creado.");
            await load();
        } catch (error) { alert(error.message, true); }
    }

    async function loadTasks() {
        tasks = await apiRequest("/tareas", { signal });
        renderTasks();
    }

    function renderTasks() {
        const list = root.querySelector("#task-list");
        list.replaceChildren();
        list.className = "kanban";
        const states = ["Por iniciar", "En proceso", "Por revisar", "Completado"];
        for (const state of states) {
            const column = document.createElement("section");
            column.className = "kanban-col";
            const items = tasks.filter(task => task.status === state);
            column.innerHTML = `<div class="kanban-col-head"><h4>${escapeText(state)}</h4><span class="count">${items.length}</span></div>`;
            for (const task of items) {
                const card = document.createElement("article");
                card.className = "task-card";
                card.dataset.taskId = String(task.id);
                card.draggable = true;
                card.innerHTML = `<b>${escapeText(task.title)}</b>
                    <p class="small muted">${escapeText(task.description || "")}</p>
                    <div class="row between"><span class="small">Vence ${task.dueDate || "sin fecha"}</span>
                    <button class="table-action" type="button" data-edit>Editar</button>
                    <button class="table-action" type="button" data-delete>Eliminar</button></div>`;
                card.addEventListener("dragstart", event => event.dataTransfer.setData("text/task-id", String(task.id)), { signal });
                card.querySelector("[data-edit]").addEventListener("click", () => editTask(task), { signal });
                card.querySelector("[data-delete]").addEventListener("click", event => deleteTask(task, event.currentTarget.closest(".task-card")), { signal });
                column.append(card);
            }
            column.addEventListener("dragover", event => event.preventDefault(), { signal });
            column.addEventListener("drop", event => {
                event.preventDefault();
                moveTask(event.dataTransfer.getData("text/task-id"), state);
            }, { signal });
            list.append(column);
        }
    }

    async function moveTask(id, status) {
        const task = tasks.find(item => String(item.id) === String(id));
        if (!task || task.status === status) return;
        try {
            await apiRequest(`/tareas/${task.id}`, {
                method: "PUT", signal,
                body: JSON.stringify({ title: task.title, description: task.description || "",
                    status, priority: task.priority, dueDate: task.dueDate })
            });
            await loadTasks();
        } catch (error) { alert(error.message, true); }
    }

    async function deleteTask(task, card) {
        if (!window.confirm(`¿Eliminar la tarea "${task.title}"?`)) return;
        try {
            await apiRequest(`/tareas/${task.id}`, { method: "DELETE", signal });
            await window.TalmoMotion?.remove(card);
            await loadTasks();
        } catch (error) { alert(error.message, true); }
    }

    async function editTask(task = null) {
        const title = window.prompt(task ? "Título de la tarea" : "Título de la nueva tarea", task?.title || "");
        if (!title?.trim()) return;
        const status = window.prompt("Estado: Por iniciar, En proceso, Por revisar, Completado", task?.status || "Por iniciar");
        if (!status) return;
        const body = { title: title.trim(), description: task?.description || "", status, priority: task?.priority ?? 2, dueDate: task?.dueDate || null };
        try {
            await apiRequest(task ? `/tareas/${task.id}` : "/tareas", {
                method: task ? "PUT" : "POST", signal, body: JSON.stringify(body)
            });
            await loadTasks();
        } catch (error) { alert(error.message, true); }
    }

    root.querySelector("#followup-tabs").addEventListener("click", event => {
        const button = event.target.closest("[data-view]");
        if (!button) return;
        view = button.dataset.view;
        render();
    }, { signal });
    root.querySelector("#new-case").addEventListener("click", () => { root.querySelector("#case-modal").hidden = false; }, { signal });
    root.querySelector("#new-case").addEventListener("click", loadStudents, { signal });
    root.querySelector("#case-form").addEventListener("submit", createCase, { signal });
    root.querySelector("#case-close").addEventListener("click", () => { root.querySelector("#case-modal").hidden = true; }, { signal });
    root.querySelector("#new-task").addEventListener("click", () => editTask(), { signal });
    root.querySelector("#task-list").addEventListener("click", event => {
        const button = event.target.closest("[data-task-new]");
        if (button) editTask();
    }, { signal });

    function showError(error) {
        if (signal.aborted) return;
        const message = error?.message || "No se pudo cargar el tablero.";
        alert(message, true);
        const board = root.querySelector("#kanban");
        board.replaceChildren();
        const failure = document.createElement("p");
        failure.className = "resumen-placeholder";
        failure.setAttribute("role", "alert");
        failure.textContent = `No se pudo cargar Seguimiento: ${message}`;
        const retry = document.createElement("button");
        retry.type = "button";
        retry.className = "btn btn--ghost btn--sm";
        retry.textContent = "Reintentar";
        retry.addEventListener("click", () => load().catch(showError), { signal });
        board.append(failure, retry);
    }
    load().catch(showError);
    return () => {
        controller.abort();
        clearTimeout(alert.timer);
        window.TalmoMotion?.destroy(root);
    };
}

function escapeText(value) {
    return String(value ?? "").replace(/[&<>"']/g, char => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" }[char]));
}
