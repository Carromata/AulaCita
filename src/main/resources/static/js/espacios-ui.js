(function () {
    "use strict";

    const body = () => document.getElementById("drawer-body");
    const h = value => window.escapeHtml(value ?? "");
    let currentSelection = null;

    async function openSpace(id, date = window.todayLima()) {
        const space = await window.apiRequest(`/api/mapa-2d/espacios/${encodeURIComponent(id)}?fecha=${date}`);
        showSpace(space, date);
    }

    async function openTeacher(id, date = window.todayLima()) {
        const teacher = await window.apiRequest(`/api/mapa-2d/docentes/${encodeURIComponent(id)}?fecha=${date}`);
        showTeacher(teacher, date);
    }

    function showSpace(space, date) {
        currentSelection = { type: "space", id: space.id, date };
        const actions = space.docenteId
            ? `<button type="button" class="drawer-space-teacher" data-open-teacher="${h(space.docenteId)}">${h(space.docente || "Ver docente")}</button>`
            : h("Sin docente asignado");
        const details = `<dl class="kv">
            <dt>Ambiente</dt><dd>${h(space.nombre)}</dd>
            <dt>Piso</dt><dd>${h(space.pisoNumero || space.piso)}</dd>
            <dt>Pabellón</dt><dd>${h(space.pabellon || "—")}</dd>
            <dt>Tipo</dt><dd>${h(space.tipo)}</dd>
            <dt>Estado</dt><dd>${h(space.estado)}</dd>
            <dt>Capacidad</dt><dd>${space.capacidad == null ? "No definida" : `${space.capacidad} personas`}</dd>
            <dt>Docente asignado</dt><dd>${actions}</dd>
        </dl>`;
        const groups = [
            { id: "today", title: "Hoy / Pendientes", items: space.hoy || [] },
            { id: "upcoming", title: "Próximas", items: space.futuras || [] },
            { id: "history", title: "Historial", items: space.historial || [] }
        ];
        const tabs = `<div class="map-activity-tabs" role="tablist" aria-label="Actividad del aula">
            ${groups.map((group, index) => `<button type="button" role="tab" id="activity-tab-${group.id}"
                aria-controls="activity-panel-${group.id}" aria-selected="${index === 0}"
                tabindex="${index === 0 ? 0 : -1}" data-activity-tab="${group.id}">
                ${group.title}<span>${group.items.length}</span></button>`).join("")}
        </div>`;
        const panels = groups.map((group, index) => `<section class="map-activity-panel"
            role="tabpanel" id="activity-panel-${group.id}" aria-labelledby="activity-tab-${group.id}"
            data-activity-panel="${group.id}"${index ? " hidden" : ""}>
            ${group.items.length ? group.items.map(activityHtml).join("") :
                `<p class="muted small">${index === 0 ? "No hay citas para hoy." : index === 1 ? "No hay citas próximas." : "No hay citas anteriores registradas."}</p>`}
        </section>`).join("");
        const query = new URLSearchParams({ espacioId: space.id });
        if (space.docenteId) query.set("docenteId", space.docenteId);
        window.TalmoDrawer.open(space.nombre, `${space.pabellon || "Ambiente"} · Piso ${space.pisoNumero || space.piso} · ${space.estado}`,
            `${details}<h3 class="section-title mt-2">Actividad del aula</h3>${tabs}${panels}`,
            `<a class="btn btn-primary btn-sm" href="/citas?${query}">＋ Agendar cita en esta aula</a>`);
        const drawerBody = body();
        drawerBody.querySelectorAll("[data-open-teacher]").forEach(button => {
            button.addEventListener("click", () => openTeacher(button.dataset.openTeacher, date)
                .catch(showError));
        });
        drawerBody.querySelectorAll("[data-activity-tab]").forEach(button => {
            button.addEventListener("click", () => {
                drawerBody.querySelectorAll("[data-activity-tab]").forEach(tab => {
                    const selected = tab === button;
                    tab.setAttribute("aria-selected", String(selected));
                    tab.tabIndex = selected ? 0 : -1;
                });
                drawerBody.querySelectorAll("[data-activity-panel]").forEach(panel => {
                    panel.hidden = panel.dataset.activityPanel !== button.dataset.activityTab;
                });
            });
        });
    }

    function activityHtml(appointment) {
        return `<article class="map-activity-item">
            <div class="row between"><strong>${h(appointment.codigo)}</strong>
                <span class="mono">${window.fmtTime(appointment.horaInicio)}–${window.fmtTime(appointment.horaFin)}</span></div>
            <p>${h(appointment.estudiante)} · ${h(appointment.estado)}</p>
            <p class="muted small">${h(appointment.docente)} · Apoderado: ${h(appointment.apoderado)}</p>
            ${appointment.fecha ? `<time class="muted small" datetime="${h(appointment.fecha)}">${h(appointment.fecha)}</time>` : ""}
        </article>`;
    }

    function showTeacher(teacher, date) {
        currentSelection = { type: "teacher", id: teacher.id, date };
        const details = `<dl class="kv">
            <dt>Docente</dt><dd>${h(teacher.nombre)}</dd>
            <dt>Ambiente</dt><dd>${h(teacher.espacio || "Sin aula asignada")}</dd>
            <dt>Capacidad</dt><dd>${teacher.capacidad == null ? "No definida" : `${teacher.capacidad} personas`}</dd>
        </dl>`;
        showDrawer(teacher.nombre, "Ficha docente · citas autorizadas del día",
            details, teacher.citas || [], date, teacher.id);
    }

    function showDrawer(title, subtitle, details, appointments, date, teacherId) {
        const list = appointments.length
            ? appointments.map(appointment => appointmentHtml(appointment)).join("")
            : '<p class="muted small">No hay citas autorizadas para este día.</p>';
        const footer = `<a class="btn btn-primary btn-sm" href="/citas${teacherId ? `?docenteId=${encodeURIComponent(teacherId)}` : ""}">+ Agendar cita</a>`;
        window.TalmoDrawer.open(title, subtitle,
            `${details}<h3 class="section-title mt-2">Citas del día</h3><div class="drawer-citas">${list}</div>`,
            footer);
        const drawerBody = body();
        drawerBody.querySelectorAll("[data-open-teacher]").forEach(button => {
            button.addEventListener("click", () => openTeacher(button.dataset.openTeacher, date)
                .catch(showError));
        });
        drawerBody.querySelectorAll("[data-schedule]").forEach(button => {
            button.addEventListener("click", () => changeSchedule(button, date));
        });
        drawerBody.querySelectorAll("[data-status-save]").forEach(button => {
            button.addEventListener("click", () => changeStatus(button, date));
        });
    }

    function appointmentHtml(appointment) {
        const permitted = appointment.accionesPermitidas || [];
        const canSchedule = permitted.includes("DESPLAZAR");
        const canChangeStatus = permitted.length > 0;
        const allowedStatuses = appointment.estado === "Pendiente"
            ? ["Pendiente", "Confirmada", "Cancelada"]
            : appointment.estado === "Confirmada"
                ? ["Confirmada", "Completada", "No asistió", "Cancelada"]
                : [appointment.estado];
        const options = allowedStatuses
            .map(status => `<option value="${status}"${status === appointment.estado ? " selected" : ""}>${status}</option>`)
            .join("");
        return `<article class="drawer-cita" data-appointment="${h(appointment.id)}" data-status-current="${h(appointment.estado)}">
            <div class="row between"><strong>${h(appointment.codigo)}</strong><span class="mono">${window.fmtTime(appointment.horaInicio)}–${window.fmtTime(appointment.horaFin)}</span></div>
            <p class="small">${h(appointment.estudiante)} · ${h(appointment.docente)}</p>
            <p class="muted small">${h(appointment.motivo || "Sin motivo especificado")} · ${h(appointment.estado)}</p>
            <div class="drawer-cita__controls"${canSchedule ? "" : " hidden"}>
                <button class="btn btn-ghost btn-sm" type="button" data-schedule="move:-15">‹ 15m</button>
                <button class="btn btn-ghost btn-sm" type="button" data-schedule="move:15">15m ›</button>
                <button class="btn btn-ghost btn-sm" type="button" data-schedule="duration:-15">− 15m</button>
                <button class="btn btn-ghost btn-sm" type="button" data-schedule="duration:15">+ 15m</button>
            </div>
            <div class="drawer-cita__controls"${canChangeStatus ? "" : " hidden"}>
                <label class="sr-only" for="status-${h(appointment.id)}">Estado de cita ${h(appointment.codigo)}</label>
                <select class="drawer-status" id="status-${h(appointment.id)}" data-status${canChangeStatus ? "" : " disabled"}>
                    ${options}
                </select>
                <button class="btn btn-ghost btn-sm" type="button" data-status-save>Actualizar estado</button>
            </div>
        </article>`;
    }

    async function changeSchedule(button, date) {
        const item = button.closest("[data-appointment]");
        const appointmentId = item.dataset.appointment;
        const [operation, rawMinutes] = button.dataset.schedule.split(":");
        const delta = Number(rawMinutes);
        const appointment = await loadVersionedAppointment(appointmentId, date);
        const start = toMinutes(appointment.horaInicio);
        const end = toMinutes(appointment.horaFin);
        const nextStart = start + (operation === "move" ? delta : 0);
        const nextEnd = end + (operation === "move" || operation === "duration" ? delta : 0);
        if (nextStart < 8 * 60 || nextEnd > 19 * 60 || nextStart >= nextEnd) {
            window.showToast("El ajuste debe quedar entre las 08:00 y las 19:00.");
            return;
        }
        try {
            await window.TalmoSchedule.change(
                { ...appointment, id: appointmentId }, fromMinutes(nextStart), fromMinutes(nextEnd),
                () => reloadDrawer(date));
        } catch (error) {
            showError(error);
        }
    }

    async function loadVersionedAppointment(id, date) {
        let appointment = null;
        for (let page = 0; page < 100; page++) {
            const appointments = await window.apiRequest(`/citas?pagina=${page}&limite=100`);
            appointment = appointments.find(item => String(item.id) === String(id)) || null;
            if (appointment || appointments.length < 100) break;
        }
        if (!appointment) throw new Error("No se encontró la versión actual de la cita.");
        if (appointment.date !== date) throw new Error("La cita ya no corresponde a la fecha consultada.");
        return {
            version: appointment.version,
            horaInicio: appointment.startTime,
            horaFin: appointment.endTime
        };
    }

    async function changeStatus(button, date) {
        const item = button.closest("[data-appointment]");
        const id = item.dataset.appointment;
        const status = item.querySelector("[data-status]").value;
        if (status === item.dataset.statusCurrent) {
            window.showToast("No hay cambios de estado para guardar.");
            return;
        }
        try {
            const appointment = await loadVersionedAppointment(id, date);
            if (status === "Confirmada") {
                await window.apiRequest(`/citas/${id}/confirmar`, {
                    method: "POST",
                    headers: { "If-Match": appointment.version }
                });
            } else if (status === "Completada" || status === "No asistió") {
                await window.apiRequest(`/citas/${id}/asistencia`, {
                    method: "POST",
                    body: JSON.stringify({ attended: status === "Completada", version: appointment.version })
                });
            } else if (status === "Cancelada") {
                const reason = window.prompt("Motivo de cancelación:");
                if (!reason?.trim()) return;
                await window.apiRequest(`/citas/${id}/cancelar`, {
                    method: "POST",
                    body: JSON.stringify({ reason: reason.trim(), version: appointment.version })
                });
            } else {
                window.showToast("Selecciona una acción válida para el estado actual.");
                return;
            }
            window.showToast("Estado de cita actualizado.");
            await reloadDrawer(date);
        } catch (error) {
            showError(error);
        }
    }

    async function reloadDrawer(date) {
        if (currentSelection?.type === "teacher") return openTeacher(currentSelection.id, date);
        if (currentSelection?.type === "space") return openSpace(currentSelection.id, date);
    }

    function toMinutes(value) {
        const [hours, minutes] = String(value).slice(0, 5).split(":").map(Number);
        return hours * 60 + minutes;
    }
    function fromMinutes(value) {
        return `${String(Math.floor(value / 60)).padStart(2, "0")}:${String(value % 60).padStart(2, "0")}:00`;
    }
    function showError(error) {
        window.showToast(error?.message || "No se pudo completar la acción.");
    }

    window.TalmoSpaceDrawer = { openSpace, openTeacher };
    window.TalmoSchedule = {
        async change(appointment, horaInicio, horaFin, onChanged = () => {}) {
            const original = {
                horaInicio: appointment.horaInicio || appointment.startTime,
                horaFin: appointment.horaFin || appointment.endTime
            };
            const updated = await window.apiRequest(`/api/citas/${appointment.id}/horario`, {
                method: "PATCH",
                body: JSON.stringify({ horaInicio, horaFin, version: appointment.version })
            });
            window.showToast("Horario actualizado", {
                actionLabel: "Deshacer (Undo)",
                onAction: async () => {
                    try {
                        await window.apiRequest(`/api/citas/${appointment.id}/horario`, {
                            method: "PATCH",
                            body: JSON.stringify({ ...original, version: updated.version })
                        });
                        await onChanged();
                    } catch (error) {
                        showError(error);
                    }
                }
            });
            await onChanged(updated);
            return updated;
        }
    };
})();
