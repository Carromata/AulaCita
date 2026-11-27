export function mount(root, context = {}) {
    if (!root || !root.matches("#mapa-view")) return () => {};
    const apiRequest = context.apiRequest || window.apiRequest;
    if (!apiRequest) throw new Error("No se pudo inicializar la sesión de AulaCita.");

    const canvas = root.querySelector("#map-canvas");
    const tabs = root.querySelector("#map-floor-tabs");
    const notice = root.querySelector("#map-notice");
    const modal = document.getElementById("map-space-modal");
    const form = modal?.querySelector("#map-space-form");
    const controller = new AbortController();
    const { signal } = controller;
    const floors = new Set([1, 2, 3]);
    let spaces = [];
    let selectedFloor = 1;
    let scale = 1;
    let editing = false;
    let draggedId = null;
    let suppressClick = false;
    let noticeTimer;
    let modalTimer;
    let previousFocus = null;
    let editableSpaces = null;
    let refreshTimer;
    let disposed = false;

    function setState(state, message = "") {
        root.dataset.state = state;
        root.setAttribute("aria-busy", String(state === "loading"));
        canvas.setAttribute("aria-busy", String(state === "loading"));
        notice.textContent = message;
        notice.hidden = !message || (state !== "error" && state !== "success");
        notice.classList.toggle("resumen-error", state === "error");
    }

    function showNotice(message, error = false) {
        notice.textContent = message;
        notice.hidden = false;
        notice.classList.toggle("resumen-error", error);
        window.clearTimeout(noticeTimer);
        noticeTimer = window.setTimeout(() => { if (!disposed) notice.hidden = true; }, 5000);
    }

    async function load() {
        setState("loading");
        try {
            const data = await apiRequest("/api/mapa-2d", { signal });
            if (disposed) return;
            spaces = (data.espacios || []).map(space => ({
                ...space,
                pisoNumero: Number(space.pisoNumero || floorFromLabel(space.piso)),
                pabellon: space.pabellon || "Atención",
                posX: Number.isInteger(space.posX) ? space.posX : 0,
                posY: Number.isInteger(space.posY) ? space.posY : 0
            }));
            for (const space of spaces) floors.add(space.pisoNumero);
            renderFloorTabs();
            renderFloor();
            const date = data.fecha ? window.fmtDate(data.fecha) : "";
            root.querySelector("#map-updated").textContent =
                `Actualizado ${date}${data.hora ? ` a las ${window.fmtTime(data.hora)}` : ""} · ${spaces.length} espacios`;
            setState(spaces.length ? "success" : "empty");
            window.TalmoMotion?.enter(root);
        } catch (error) {
            if (disposed) return;
            setState("error", error.message || "No se pudo cargar el plano.");
            canvas.textContent = "No se pudo cargar el plano.";
        }
    }

    function floorFromLabel(label) {
        const match = String(label || "").match(/\d+/);
        return match ? Number(match[0]) : 1;
    }

    function renderFloorTabs() {
        for (const floor of [...floors].sort((a, b) => a - b)) {
            let tab = tabs.querySelector(`[data-floor="${floor}"]`);
            if (!tab) {
                tab = document.createElement("button");
                tab.type = "button";
                tab.className = "map-floor-tab";
                tab.dataset.floor = String(floor);
                tab.textContent = `Piso ${floor}`;
                tabs.insertBefore(tab, root.querySelector("#map-add-floor"));
            }
            tab.classList.toggle("is-active", floor === selectedFloor);
            tab.setAttribute("aria-selected", String(floor === selectedFloor));
            tab.tabIndex = floor === selectedFloor ? 0 : -1;
        }
    }

    function renderFloor() {
        const nextContent = document.createElement("div");
        nextContent.className = "map-floor-content";
        nextContent.setAttribute("role", "tabpanel");
        nextContent.setAttribute("aria-label", `Plano del piso ${selectedFloor}`);
        const currentRooms = spaces.filter(space => space.pisoNumero === selectedFloor);
        const pavilions = [...new Set(currentRooms.map(space => space.pabellon))].sort((a, b) => a.localeCompare(b, "es"));

        if (!pavilions.length) {
            const empty = document.createElement("div");
            empty.className = "map-floor-empty";
            empty.innerHTML = "<strong>Este piso aún no tiene espacios.</strong><span>Activa la edición para agregar el primer ambiente.</span>";
            nextContent.append(empty);
        } else {
            for (const pavilion of pavilions) {
                const section = document.createElement("section");
                section.className = "map-pavilion";
                section.dataset.pavilion = pavilion;
                section.dataset.floor = String(selectedFloor);
                const heading = document.createElement("h2");
                heading.className = "map-pavilion__title";
                heading.textContent = pavilion;
                const grid = document.createElement("div");
                grid.className = "map-room-grid";
                const group = currentRooms.filter(space => space.pabellon === pavilion)
                    .sort((a, b) => a.posY - b.posY || a.posX - b.posX || a.nombre.localeCompare(b.nombre, "es"));
                group.forEach((space, index) => {
                    const card = roomCard(space);
                    card.style.setProperty("--map-index", String(index));
                    grid.append(card);
                });
                section.append(heading, grid);
                nextContent.append(section);
            }
        }
        canvas.replaceChildren(nextContent);
        canvas.classList.remove("is-transitioning");
        if (!matchMedia("(prefers-reduced-motion: reduce)").matches) {
            requestAnimationFrame(() => {
                canvas.classList.add("is-transitioning");
                canvas.querySelectorAll(".map-room").forEach(card => card.classList.add("is-entered"));
            });
        }
        applyZoom();
    }

    function roomCard(space) {
        const card = document.createElement("article");
        card.className = "map-room";
        card.dataset.id = space.id;
        card.dataset.floor = String(space.pisoNumero);
        card.dataset.pavilion = space.pabellon;
        card.dataset.state = space.estado;
        card.draggable = editing;
        const main = document.createElement("button");
        main.type = "button";
        main.className = "map-room__main";
        main.setAttribute("aria-label", `${space.nombre}, ${stateLabel(space.estado)}, ${space.pabellon}, piso ${space.pisoNumero}`);
        const name = document.createElement("strong");
        name.textContent = space.nombre;
        const meta = document.createElement("span");
        meta.className = "map-room__meta";
        meta.textContent = `${space.tipo || "AMBIENTE"}${space.capacidad ? ` · ${space.capacidad} personas` : ""}`;
        const status = document.createElement("span");
        status.className = "map-room__status";
        const dot = document.createElement("i");
        const statusText = document.createElement("span");
        statusText.textContent = stateLabel(space.estado);
        status.append(dot, statusText);
        main.append(name, meta, status);
        card.append(main);

        if (editing) {
            const actions = document.createElement("div");
            actions.className = "map-room__actions";
            const edit = document.createElement("button");
            edit.type = "button";
            edit.className = "btn btn--ghost btn--sm";
            edit.dataset.spaceAction = "edit";
            edit.textContent = "Editar";
            const remove = document.createElement("button");
            remove.type = "button";
            remove.className = "btn btn--ghost btn--sm map-room__remove";
            remove.dataset.spaceAction = "remove";
            remove.textContent = "Desactivar";
            actions.append(edit, remove);
            card.append(actions);
        }
        return card;
    }

    function stateLabel(state) {
        return ({ LIBRE: "LIBRE", EN_CITA: "EN CITA", OCUPADO: "OCUPADO", NO_DISPONIBLE: "NO DISPONIBLE" })[state] || state;
    }

    function applyZoom() {
        canvas.style.transform = `scale(${scale})`;
        canvas.style.transformOrigin = "top left";
    }

    function setEditing(value) {
        editing = value;
        root.classList.toggle("is-map-editing", editing);
        const toggle = root.querySelector("#map-edit-toggle");
        toggle?.setAttribute("aria-pressed", String(editing));
        if (toggle) toggle.textContent = editing ? "Listo" : "Editar plano";
        root.querySelector("#map-new-space").hidden = !editing;
        root.querySelector("#map-add-floor").hidden = !editing;
        root.querySelector("#map-edit-hint").hidden = !editing;
        renderFloor();
    }

    async function editableRoom(id) {
        if (!editableSpaces) editableSpaces = await apiRequest("/api/gestion/espacios", { signal });
        const room = editableSpaces.find(item => String(item.id) === String(id));
        if (!room) throw new Error("No se encontró la versión editable de este espacio.");
        return room;
    }

    async function openEditor(room = null) {
        window.clearTimeout(modalTimer);
        form.reset();
        modal.querySelector("#map-space-id").value = "";
        modal.querySelector("#map-space-version").value = "";
        modal.querySelector("#map-space-modal-title").textContent = room ? "Editar espacio" : "Nuevo espacio";
        modal.querySelector("#map-space-name").value = room?.nombre || "";
        modal.querySelector("#map-space-pavilion").value = room?.pabellon || "Atención";
        modal.querySelector("#map-space-floor").value = room?.pisoNumero || selectedFloor;
        modal.querySelector("#map-space-type").value = room?.tipo || "AULA";
        modal.querySelector("#map-space-capacity").value = room?.capacidad ?? "";
        modal.querySelector("#map-space-state").value = room?.estadoOperativo || "OPERATIVO";
        if (room) {
            modal.querySelector("#map-space-id").value = String(room.id);
            modal.querySelector("#map-space-version").value = room.version;
        }
        previousFocus = document.activeElement;
        modal.hidden = false;
        requestAnimationFrame(() => modal.classList.add("is-open"));
        modal.querySelector("#map-space-name").focus();
    }

    function closeEditor() {
        modal.classList.remove("is-open");
        window.clearTimeout(modalTimer);
        modalTimer = window.setTimeout(() => { modal.hidden = true; }, 220);
        previousFocus?.focus?.();
    }

    async function saveSpace(event) {
        event.preventDefault();
        if (!form.reportValidity()) return;
        const id = modal.querySelector("#map-space-id").value;
        const floor = Number(modal.querySelector("#map-space-floor").value);
        const body = {
            nombre: modal.querySelector("#map-space-name").value.trim(),
            pabellon: modal.querySelector("#map-space-pavilion").value.trim(),
            piso: `Planta ${floor}`,
            tipo: modal.querySelector("#map-space-type").value,
            capacidad: modal.querySelector("#map-space-capacity").value
                ? Number(modal.querySelector("#map-space-capacity").value) : null,
            estadoOperativo: modal.querySelector("#map-space-state").value
        };
        try {
            if (id) {
                const room = await apiRequest(`/api/gestion/espacios/${id}`, {
                    method: "PATCH",
                    signal,
                    body: JSON.stringify({ ...body, activo: true, version: modal.querySelector("#map-space-version").value })
                });
                editableSpaces = editableSpaces.map(item => item.id === room.id ? room : item);
            } else {
                const room = await apiRequest("/api/gestion/espacios", { method: "POST", signal, body: JSON.stringify(body) });
                editableSpaces?.push(room);
            }
            floors.add(floor);
            selectedFloor = floor;
            closeEditor();
            await load();
            setEditing(true);
            showNotice(id ? "Espacio actualizado." : "Espacio creado.");
        } catch (error) {
            showNotice(error.message || "No se pudo guardar el espacio.", true);
        }
    }

    async function deactivateSpace(card) {
        const id = card.dataset.id;
        if (!window.confirm("¿Desactivar este espacio? Las citas futuras activas impedirán la operación.")) return;
        try {
            const room = await editableRoom(id);
            await apiRequest(`/api/gestion/espacios/${id}`, {
                method: "DELETE", signal, headers: { "If-Match": room.version }
            });
            editableSpaces = editableSpaces.map(item => item.id === room.id ? { ...item, activo: false } : item);
            await load();
            setEditing(true);
            showNotice("Espacio desactivado.");
        } catch (error) {
            showNotice(error.message || "No se pudo desactivar el espacio.", true);
        }
    }

    function serializeLayout() {
        return spaces.map(space => ({
            id: Number(space.id),
            piso: space.pisoNumero,
            pabellon: space.pabellon,
            posX: space.posX,
            posY: space.posY
        }));
    }

    async function saveLayout() {
        try {
            await apiRequest("/api/mapa-2d/layout", {
                method: "PUT", signal, body: JSON.stringify({ espacios: serializeLayout() })
            });
            await load();
            setEditing(true);
            showNotice("Distribución del plano guardada.");
        } catch (error) {
            await load();
            setEditing(true);
            showNotice(error.message || "No se pudo guardar la distribución.", true);
        }
    }

    function reindexGroup(floor, pavilion) {
        const group = spaces.filter(space => space.pisoNumero === floor && space.pabellon === pavilion)
            .sort((a, b) => a.posY - b.posY || a.posX - b.posX);
        group.forEach((space, index) => {
            space.posX = index % 4;
            space.posY = Math.floor(index / 4);
        });
    }

    function moveRoom(id, floor, pavilion, beforeId = null) {
        const space = spaces.find(item => String(item.id) === String(id));
        if (!space) return;
        const oldFloor = space.pisoNumero;
        const oldPavilion = space.pabellon;
        space.pisoNumero = floor;
        space.pabellon = pavilion;
        const group = spaces.filter(item => item.pisoNumero === floor && item.pabellon === pavilion && item !== space)
            .sort((a, b) => a.posY - b.posY || a.posX - b.posX);
        const target = beforeId ? group.findIndex(item => String(item.id) === String(beforeId)) : -1;
        group.splice(target < 0 ? group.length : target, 0, space);
        group.forEach((item, index) => {
            item.posX = index % 4;
            item.posY = Math.floor(index / 4);
        });
        reindexGroup(oldFloor, oldPavilion);
        selectedFloor = floor;
        renderFloorTabs();
        renderFloor();
        suppressClick = true;
        window.setTimeout(() => { suppressClick = false; }, 0);
        saveLayout();
    }

    tabs.addEventListener("click", event => {
        const tab = event.target.closest("[data-floor]");
        if (!tab || tab.id === "map-add-floor") return;
        selectedFloor = Number(tab.dataset.floor);
        renderFloorTabs();
        renderFloor();
    }, { signal });
    tabs.addEventListener("keydown", event => {
        if (!["ArrowLeft", "ArrowRight"].includes(event.key)) return;
        const available = [...tabs.querySelectorAll('[role="tab"]:not([hidden])')];
        const current = available.indexOf(document.activeElement);
        if (current < 0 || available.length < 2) return;
        event.preventDefault();
        const next = (current + (event.key === "ArrowRight" ? 1 : available.length - 1)) % available.length;
        available[next].focus();
        available[next].click();
    }, { signal });
    root.querySelector("#map-add-floor").addEventListener("click", () => {
        const next = Math.max(...floors) + 1;
        if (next > 20) {
            showNotice("El plano admite hasta 20 pisos.", true);
            return;
        }
        floors.add(next);
        selectedFloor = next;
        renderFloorTabs();
        renderFloor();
    }, { signal });
    root.querySelector("#map-edit-toggle")?.addEventListener("click", () => setEditing(!editing), { signal });
    root.querySelector("#map-new-space").addEventListener("click", () => openEditor().catch(error => showNotice(error.message, true)), { signal });
    root.querySelector("#map-refresh").addEventListener("click", load, { signal });
    root.querySelector("#map-zoom-in").addEventListener("click", () => { scale = Math.min(1.6, scale + .1); applyZoom(); }, { signal });
    root.querySelector("#map-zoom-out").addEventListener("click", () => { scale = Math.max(.75, scale - .1); applyZoom(); }, { signal });
    root.querySelector("#map-reset").addEventListener("click", () => { scale = 1; applyZoom(); }, { signal });
    modal.querySelector("#map-space-close").addEventListener("click", closeEditor, { signal });
    modal.querySelector("#map-space-cancel").addEventListener("click", closeEditor, { signal });
    modal.addEventListener("click", event => { if (event.target === modal) closeEditor(); }, { signal });
    modal.addEventListener("keydown", event => {
        if (event.key === "Escape") closeEditor();
        if (event.key !== "Tab") return;
        const focusable = [...modal.querySelectorAll('button:not([disabled]), input:not([type="hidden"]):not([disabled]), select:not([disabled])')]
            .filter(element => !element.hidden);
        if (!focusable.length) return;
        const first = focusable[0];
        const last = focusable[focusable.length - 1];
        if (event.shiftKey && document.activeElement === first) {
            event.preventDefault();
            last.focus();
        } else if (!event.shiftKey && document.activeElement === last) {
            event.preventDefault();
            first.focus();
        }
    }, { signal });
    form.addEventListener("submit", saveSpace, { signal });
    root.addEventListener("click", event => {
        if (suppressClick) return;
        const card = event.target.closest(".map-room");
        if (!card) return;
        const action = event.target.closest("[data-space-action]")?.dataset.spaceAction;
        if (action === "remove") {
            deactivateSpace(card);
            return;
        }
        if (action === "edit") {
            editableRoom(card.dataset.id)
                .then(openEditor)
                .catch(error => showNotice(error.message || "No se pudo abrir el editor.", true));
            return;
        }
        if (!editing) {
            window.TalmoSpaceDrawer.openSpace(card.dataset.id)
                .catch(error => showNotice(error.message || "No se pudo abrir la ficha del ambiente.", true));
        }
    }, { signal });
    canvas.addEventListener("dragstart", event => {
        const card = event.target.closest(".map-room");
        if (!editing || !card) return;
        draggedId = card.dataset.id;
        event.dataTransfer.effectAllowed = "move";
        event.dataTransfer.setData("text/plain", draggedId);
        requestAnimationFrame(() => card.classList.add("is-dragging"));
    }, { signal });
    canvas.addEventListener("dragend", event => event.target.closest(".map-room")?.classList.remove("is-dragging"), { signal });
    canvas.addEventListener("dragover", event => {
        if (editing && (event.target.closest(".map-room") || event.target.closest(".map-pavilion"))) event.preventDefault();
    }, { signal });
    canvas.addEventListener("drop", event => {
        if (!editing || !draggedId) return;
        event.preventDefault();
        const targetCard = event.target.closest(".map-room");
        const targetPavilion = event.target.closest(".map-pavilion");
        const floor = Number(targetPavilion?.dataset.floor || targetCard?.dataset.floor || selectedFloor);
        const pavilion = targetPavilion?.dataset.pavilion || targetCard?.dataset.pavilion
            || spaces.find(item => String(item.id) === draggedId)?.pabellon || "Atención";
        const beforeId = targetCard?.dataset.id === draggedId ? null : targetCard?.dataset.id || null;
        moveRoom(draggedId, floor, pavilion, beforeId);
        draggedId = null;
    }, { signal });
    tabs.addEventListener("dragover", event => {
        if (editing && event.target.closest("[data-floor]") && event.target.id !== "map-add-floor") event.preventDefault();
    }, { signal });
    tabs.addEventListener("drop", event => {
        const tab = event.target.closest("[data-floor]");
        if (!editing || !draggedId || !tab || tab.id === "map-add-floor") return;
        event.preventDefault();
        const room = spaces.find(item => String(item.id) === draggedId);
        moveRoom(draggedId, Number(tab.dataset.floor), room?.pabellon || "Atención");
        draggedId = null;
    }, { signal });

    load();
    refreshTimer = window.setInterval(() => { if (!editing) load(); }, 60_000);
    return () => {
        disposed = true;
        controller.abort();
        window.clearInterval(refreshTimer);
        window.clearTimeout(noticeTimer);
        window.clearTimeout(modalTimer);
        window.TalmoMotion?.destroy(root);
    };
}
