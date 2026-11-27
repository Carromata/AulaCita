export function mount(root, context = {}) {
    const apiRequest = context.apiRequest || window.apiRequest;
    if (!root || !apiRequest) return () => {};
    const controller = new AbortController();
    const { signal } = controller;
    const notice = root.querySelector("#team-notice");
    const grid = root.querySelector("#team-grid");
    const memberDialog = document.getElementById("member-dialog");
    const detailDialog = document.getElementById("detail-dialog");
    let members = [];
    let selectedTeacher = null;
    let noticeTimer;

    function message(text, error = false) {
        notice.textContent = text;
        notice.className = `alert ${error ? "alert-error" : "alert-success"}`;
        notice.hidden = false;
        clearTimeout(noticeTimer);
        noticeTimer = setTimeout(() => { notice.hidden = true; }, 5000);
    }

    function request(path, options = {}) {
        return apiRequest(path, { ...options, signal });
    }

    function render() {
        const search = root.querySelector("#team-search").value.trim().toLocaleLowerCase("es");
        const role = root.querySelector("#team-role").value;
        const level = root.querySelector("#team-level").value;
        const active = root.querySelector("#team-active").value;
        const filtered = members.filter(member =>
            (!search || `${member.name} ${member.email}`.toLocaleLowerCase("es").includes(search))
            && (!role || member.role === role)
            && (!level || member.level === level)
            && (!active || String(member.active) === active));
        grid.replaceChildren();
        for (const member of filtered) {
            const card = document.createElement("article");
            card.className = "card team-card";
            const name = document.createElement("h2");
            name.className = "name";
            name.textContent = member.name;
            const meta = document.createElement("p");
            meta.className = "muted";
            meta.textContent = [member.role, member.level, member.area, member.room].filter(Boolean).join(" · ");
            const stats = document.createElement("p");
            stats.className = "small";
            stats.textContent = member.teacherId == null
                ? (member.active ? "Cuenta activa" : "Cuenta inactiva")
                : `${member.weeklyAvailableMinutes ?? 0} min disponibles/sem · ${member.weeklyReservedMinutes ?? 0} min reservados · ${member.completedAppointments ?? 0} completadas`;
            const state = document.createElement("span");
            state.className = `badge ${member.active ? "green" : "gray"}`;
            state.textContent = member.active ? "Activo" : "Inactivo";
            const actions = document.createElement("div");
            actions.className = "row mt-1";
            const edit = document.createElement("button");
            if (member.role !== "SuperAdministrador") {
                edit.type = "button";
                edit.className = "btn btn-ghost btn-sm";
                edit.textContent = "Editar";
                edit.addEventListener("click", () => editMember(member), { signal });
                actions.append(edit);
            }
            if (member.teacherId != null) {
                const schedule = document.createElement("button");
                schedule.type = "button";
                schedule.className = "btn btn-ghost btn-sm";
                schedule.textContent = "Disponibilidad";
                schedule.addEventListener("click", () => showTeacher(member), { signal });
                actions.append(schedule);
            }
            card.append(name, meta, stats, state, actions);
            grid.append(card);
        }
        if (!filtered.length) {
            const empty = document.createElement("p");
            empty.className = "muted";
            empty.textContent = members.length ? "No hay resultados para los filtros seleccionados." : "No hay personal registrado.";
            grid.append(empty);
        }
        root.querySelector("#team-sub").textContent = `${filtered.length} de ${members.length} integrantes`;
        window.TalmoMotion?.enter(root);
    }

    async function load() {
        const result = await request("/api/equipo");
        members = Array.isArray(result) ? result : result.directorio || [];
        render();
    }

    function editMember(member) {
        root.querySelector("#member-title").textContent = "Editar usuario";
        root.querySelector("#member-id").value = member.id;
        root.querySelector("#member-email").value = member.email;
        root.querySelector("#member-email").readOnly = true;
        root.querySelector("#password-wrap").hidden = true;
        root.querySelector("#member-first").value = member.firstName || "";
        root.querySelector("#member-last").value = member.lastName || "";
        root.querySelector("#member-mother").value = member.motherLastName || "";
        root.querySelector("#member-role").value = member.role;
        root.querySelector("#member-phone").value = member.phone || "";
        root.querySelector("#member-document-type").value = member.documentType || "";
        root.querySelector("#member-document").value = member.documentNumber || "";
        root.querySelector("#member-level").value = member.level || "";
        root.querySelector("#member-area").value = member.area || "";
        root.querySelector("#member-room").value = member.roomId || "";
        root.querySelector("#member-active").value = String(member.active);
        root.querySelector("#active-wrap").hidden = false;
        memberDialog.showModal();
    }

    function newMember() {
        root.querySelector("#member-form").reset();
        root.querySelector("#member-title").textContent = "Nuevo usuario";
        root.querySelector("#member-id").value = "";
        root.querySelector("#member-email").readOnly = false;
        root.querySelector("#password-wrap").hidden = false;
        root.querySelector("#active-wrap").hidden = true;
        memberDialog.showModal();
    }

    async function showTeacher(member) {
        selectedTeacher = member;
        root.querySelector("#detail-title").textContent = `${member.name} · Disponibilidad semanal`;
        root.querySelector("#member-detail").textContent = "Cargando disponibilidad…";
        detailDialog.showModal();
        try {
            const availability = await request(`/api/equipo/docentes/${member.teacherId}/disponibilidades`);
            const target = root.querySelector("#member-detail");
            target.replaceChildren();
            if (!availability.length) {
                target.textContent = "No hay disponibilidad semanal configurada.";
                return;
            }
            const list = document.createElement("ul");
            for (const item of availability) {
                const row = document.createElement("li");
                const summary = document.createElement("span");
                const days = ["", "Lunes", "Martes", "Miércoles", "Jueves", "Viernes", "Sábado", "Domingo"];
                summary.textContent = `${days[item.dayOfWeek]} ${item.startTime.slice(0, 5)}–${item.endTime.slice(0, 5)} · ${item.durationMinutes} min/cita${item.active ? "" : " · inactiva"}`;
                const edit = document.createElement("button");
                edit.type = "button";
                edit.className = "table-action";
                edit.textContent = "Editar";
                edit.addEventListener("click", () => editAvailability(item), { signal });
                const toggle = document.createElement("button");
                toggle.type = "button";
                toggle.className = "table-action";
                toggle.textContent = item.active ? "Desactivar" : "Activar";
                toggle.addEventListener("click", () => toggleAvailability(item), { signal });
                const actions = document.createElement("span");
                actions.className = "row";
                actions.append(edit, toggle);
                row.append(summary, actions);
                list.append(row);
            }
            target.append(list);
        } catch (error) {
            root.querySelector("#member-detail").textContent = error.message || "No se pudo consultar la disponibilidad.";
        }
    }

    async function editAvailability(item) {
        const startTime = window.prompt("Hora de inicio (HH:mm)", item.startTime.slice(0, 5));
        if (startTime === null) return;
        const endTime = window.prompt("Hora de fin (HH:mm)", item.endTime.slice(0, 5));
        if (endTime === null) return;
        const dayOfWeek = window.prompt("Día de la semana (1=lunes, 7=domingo)", item.dayOfWeek);
        if (dayOfWeek === null) return;
        const durationMinutes = window.prompt("Duración de cada cita (minutos)", item.durationMinutes);
        if (durationMinutes === null) return;
        const validFrom = window.prompt("Válido desde (AAAA-MM-DD)", item.validFrom);
        if (validFrom === null) return;
        const validUntil = window.prompt("Válido hasta (AAAA-MM-DD) o vacío", item.validUntil || "");
        if (validUntil === null) return;
        try {
            await updateAvailability(item, {
                startTime, endTime,
                dayOfWeek: Number(dayOfWeek), durationMinutes: Number(durationMinutes),
                validFrom, validUntil: validUntil || null
            });
        } catch (error) {
            message(error.message || "No se pudo actualizar la disponibilidad.", true);
        }
    }

    async function toggleAvailability(item) {
        try {
            if (item.active) {
                await request(`/api/equipo/disponibilidades/${item.id}`, { method: "DELETE" });
                await showTeacher(selectedTeacher);
                await load();
                message("Disponibilidad desactivada.");
                return;
            }
            await updateAvailability(item, { active: true });
        } catch (error) {
            message(error.message || "No se pudo actualizar la disponibilidad.", true);
        }
    }

    async function updateAvailability(item, changes) {
        const body = {
            teacherId: item.teacherId, dayOfWeek: changes.dayOfWeek ?? item.dayOfWeek,
            startTime: changes.startTime ?? item.startTime, endTime: changes.endTime ?? item.endTime,
            validFrom: changes.validFrom ?? item.validFrom,
            validUntil: changes.validUntil === undefined ? item.validUntil : changes.validUntil,
            durationMinutes: changes.durationMinutes ?? item.durationMinutes,
            active: changes.active ?? item.active
        };
        await request(`/api/equipo/disponibilidades/${item.id}`, {
            method: "PUT", body: JSON.stringify(body)
        });
        await showTeacher(selectedTeacher);
        await load();
        message("Disponibilidad actualizada.");
    }

    root.querySelector("#member-new").addEventListener("click", newMember, { signal });
    for (const selector of ["#team-search", "#team-role", "#team-level", "#team-active"]) {
        root.querySelector(selector).addEventListener("input", render, { signal });
        root.querySelector(selector).addEventListener("change", render, { signal });
    }
    for (const close of document.querySelectorAll("[data-close]")) {
        close.addEventListener("click", () => document.getElementById(close.dataset.close).close(), { signal });
    }

    root.querySelector("#member-form").addEventListener("submit", async event => {
        event.preventDefault();
        const id = root.querySelector("#member-id").value;
        const value = selector => root.querySelector(selector).value.trim();
        const base = {
            firstName: value("#member-first"), lastName: value("#member-last"),
            motherLastName: value("#member-mother") || null, role: value("#member-role"),
            phone: value("#member-phone") || null, documentType: value("#member-document-type") || null,
            documentNumber: value("#member-document") || null,
            level: value("#member-level") || null, area: value("#member-area") || null,
            roomId: value("#member-room") ? Number(value("#member-room")) : null
        };
        try {
            if (id) {
                await request(`/api/equipo/${id}`, {
                    method: "PUT", body: JSON.stringify({ ...base, active: value("#member-active") === "true" })
                });
            } else {
                await request("/api/equipo", {
                    method: "POST",
                    body: JSON.stringify({ ...base, email: value("#member-email"), password: value("#member-password") })
                });
            }
            memberDialog.close();
            await load();
            message(id ? "Usuario actualizado." : "Usuario creado.");
        } catch (error) {
            message(error.message || "No se pudo guardar el usuario.", true);
        }
    }, { signal });

    root.querySelector("#availability-form").addEventListener("submit", async event => {
        event.preventDefault();
        if (!selectedTeacher) return;
        const validUntil = root.querySelector("#availability-end-date").value || null;
        const value = selector => root.querySelector(selector).value;
        try {
            await request(`/api/equipo/docentes/${selectedTeacher.teacherId}/disponibilidades`, {
                method: "POST",
                body: JSON.stringify({
                    dayOfWeek: Number(value("#availability-day")), startTime: value("#availability-from"),
                    endTime: value("#availability-to"), validFrom: value("#availability-start-date"),
                    validUntil, durationMinutes: Number(value("#availability-duration"))
                })
            });
            await showTeacher(selectedTeacher);
            await load();
            message("Disponibilidad guardada.");
        } catch (error) {
            message(error.message || "No se pudo guardar la disponibilidad.", true);
        }
    }, { signal });

    const today = new Date();
    root.querySelector("#availability-start-date").value = new Intl.DateTimeFormat("en-CA", {
        timeZone: "America/Lima", year: "numeric", month: "2-digit", day: "2-digit"
    }).format(today);
    load().catch(error => message(error.message || "No se pudo cargar el equipo.", true));
    window.TalmoMotion?.enter(root);
    return () => {
        controller.abort();
        clearTimeout(noticeTimer);
        if (memberDialog.open) memberDialog.close();
        if (detailDialog.open) detailDialog.close();
        window.TalmoMotion?.destroy(root);
    };
}
