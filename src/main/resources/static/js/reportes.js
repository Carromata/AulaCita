export function mount(root, context = {}) {
    const apiRequest = context.apiRequest || window.apiRequest;
    if (!root || !apiRequest) return () => {};
    const controller = new AbortController();
    const { signal } = controller;
    const notice = root.querySelector("#report-notice");
    const submit = root.querySelector("#report-submit");
    let report = null;
    let appliedFilters = null;
    let noticeTimer;
    let downloadUrl = null;

    function message(text, error = false) {
        notice.textContent = text;
        notice.className = `alert ${error ? "alert-error" : "alert-success"}`;
        notice.hidden = false;
        clearTimeout(noticeTimer);
        noticeTimer = setTimeout(() => { notice.hidden = true; }, 5000);
    }

    function dateToday() {
        return new Intl.DateTimeFormat("en-CA", {
            timeZone: "America/Lima", year: "numeric", month: "2-digit", day: "2-digit"
        }).format(new Date());
    }

    function params() {
        const query = new URLSearchParams({
            desde: root.querySelector("#report-from").value,
            hasta: root.querySelector("#report-to").value
        });
        const level = root.querySelector("#report-level").value;
        if (level) query.set("nivel", level);
        return query;
    }

    function renderBars(target, items, labelOf, valueOf, valueLabel = value => String(valueOf(value))) {
        target.replaceChildren();
        if (!items.length) {
            const empty = document.createElement("p");
            empty.className = "muted";
            empty.textContent = "No hay datos para el período.";
            target.append(empty);
            return;
        }
        const max = Math.max(1, ...items.map(valueOf));
        const svg = document.createElementNS("http://www.w3.org/2000/svg", "svg");
        svg.setAttribute("class", "report-chart");
        svg.setAttribute("viewBox", `0 0 800 ${Math.max(90, items.length * 38 + 12)}`);
        svg.setAttribute("role", "img");
        svg.setAttribute("aria-label", "Comparación de resultados del período");
        items.forEach((item, index) => {
            const y = index * 38 + 5;
            const label = document.createElementNS(svg.namespaceURI, "text");
            label.setAttribute("x", "2");
            label.setAttribute("y", String(y + 17));
            label.setAttribute("font-size", "13");
            label.setAttribute("class", "report-chart-label");
            label.textContent = labelOf(item).slice(0, 24);
            const bar = document.createElementNS(svg.namespaceURI, "rect");
            bar.setAttribute("x", "190");
            bar.setAttribute("y", String(y));
            bar.setAttribute("height", "22");
            bar.setAttribute("width", String(Math.max(2, 410 * valueOf(item) / max)));
            bar.setAttribute("rx", "5");
            bar.setAttribute("class", `report-bar ${index % 2 ? "report-bar--secondary" : "report-bar--primary"}`);
            const value = document.createElementNS(svg.namespaceURI, "text");
            value.setAttribute("x", String(198 + Math.max(2, 410 * valueOf(item) / max)));
            value.setAttribute("y", String(y + 16));
            value.setAttribute("font-size", "12");
            value.setAttribute("class", "report-chart-value");
            value.textContent = valueLabel(item);
            svg.append(label, bar, value);
        });
        target.append(svg);
    }

    function render(data) {
        report = data;
        const number = value => new Intl.NumberFormat("es-PE").format(value);
        root.querySelector("#report-total").textContent = number(data.total);
        root.querySelector("#report-attended").textContent = number(data.attended);
        root.querySelector("#report-cancelled").textContent = number(data.cancelled);
        root.querySelector("#report-no-show").textContent = number(data.noShow);
        root.querySelector("#report-period").textContent = `${data.from} a ${data.to}${data.level ? ` · ${data.level}` : ""}`;
        renderBars(root.querySelector("#status-chart"), data.appointmentsByStatus,
            item => item.status, item => item.count);
        renderBars(root.querySelector("#room-chart"), data.roomUsage,
            item => item.room, item => item.appointments,
            item => `${number(item.appointments)} citas · ${number(item.reservedMinutes)} min`);
        const body = root.querySelector("#teacher-results");
        body.replaceChildren();
        if (!data.teacherLoad.length) {
            const row = body.insertRow();
            const cell = row.insertCell();
            cell.colSpan = 3;
            cell.textContent = "No hay docentes para el nivel seleccionado.";
        } else {
            for (const teacher of data.teacherLoad) {
                const row = body.insertRow();
                row.insertCell().textContent = teacher.teacher;
                row.insertCell().textContent = number(teacher.appointments);
                row.insertCell().textContent = number(teacher.reservedMinutes);
            }
        }
        for (const button of root.querySelectorAll("[data-export]")) button.disabled = false;
        window.TalmoMotion?.enter(root);
    }

    async function query(event) {
        event?.preventDefault();
        const from = root.querySelector("#report-from").value;
        const to = root.querySelector("#report-to").value;
        if (!from || !to || from > to) {
            message("La fecha inicial debe ser anterior o igual a la fecha final.", true);
            return;
        }
        submit.disabled = true;
        submit.textContent = "Consultando…";
        for (const button of root.querySelectorAll("[data-export]")) button.disabled = true;
        report = null;
        appliedFilters = null;
        const requestedFilters = params();
        try {
            const result = await apiRequest(`/api/reportes?${requestedFilters}`, { signal });
            if (!result || !Array.isArray(result.appointmentsByStatus)
                    || !Array.isArray(result.roomUsage) || !Array.isArray(result.teacherLoad)) {
                throw new Error("La respuesta del reporte no tiene el formato esperado.");
            }
            render(result);
            appliedFilters = requestedFilters;
            message("Reporte actualizado.");
        } catch (error) {
            message(error.message || "No se pudo consultar el reporte.", true);
            for (const id of ["#report-total", "#report-attended", "#report-cancelled", "#report-no-show"]) {
                root.querySelector(id).textContent = "—";
            }
            root.querySelector("#status-chart").replaceChildren();
            root.querySelector("#room-chart").replaceChildren();
            root.querySelector("#teacher-results").replaceChildren();
        } finally {
            submit.disabled = false;
            submit.textContent = "Consultar";
        }
    }

    async function download(format) {
        if (!report || !appliedFilters) return;
        const exportParams = new URLSearchParams(appliedFilters);
        exportParams.set("formato", format);
        const response = await fetch(`/api/reportes/exportar?${exportParams}`, {
            headers: { Accept: format === "pdf" ? "application/pdf" : "text/csv" },
            signal
        });
        if (!response.ok) {
            const payload = await response.json().catch(() => null);
            throw new Error(payload?.message || `No se pudo exportar el reporte (${response.status}).`);
        }
        if (downloadUrl) URL.revokeObjectURL(downloadUrl);
        downloadUrl = URL.createObjectURL(await response.blob());
        const link = document.createElement("a");
        link.href = downloadUrl;
        link.download = `aulacita-reporte-${report.from}-${report.to}.${format}`;
        document.body.append(link);
        link.click();
        link.remove();
    }

    root.querySelector("#report-form").addEventListener("submit", query, { signal });
    for (const button of root.querySelectorAll("[data-export]")) {
        button.addEventListener("click", () => download(button.dataset.export)
            .catch(error => message(error.message || "No se pudo descargar el reporte.", true)), { signal });
    }
    const today = dateToday();
    root.querySelector("#report-from").value = `${today.slice(0, 7)}-01`;
    root.querySelector("#report-to").value = today;
    window.TalmoMotion?.enter(root);
    query();
    return () => {
        controller.abort();
        clearTimeout(noticeTimer);
        if (downloadUrl) URL.revokeObjectURL(downloadUrl);
        window.TalmoMotion?.destroy(root);
    };
}
