(function () {
    "use strict";

    const aliases = new Map([
        ["SALA DE PROFESORES", "SALA-TUTORIA"],
        ["SALA DE TUTORIA", "SALA-TUTORIA"],
        ["MODULO VIRTUAL", "SALA-VIRTUAL"],
        ["SALA VIRTUAL", "SALA-VIRTUAL"],
        ["DIRECCION", "DIRECCION"],
        ["SECRETARIA", "SECRETARIA"]
    ]);

    function normalize(value) {
        return String(value || "").normalize("NFD").replace(/[\u0300-\u036f]/g, "")
            .trim().toUpperCase().replace(/\s+/g, " ");
    }

    function spaceCode(space) {
        const name = normalize(space.nombre);
        const classroom = name.match(/^AULA\s*(\d{3})$/);
        if (classroom) return `AULA-${classroom[1]}`;
        return aliases.get(name) || null;
    }

    async function renderSchoolMap(container, spaces, options = {}) {
        container.replaceChildren();
        const response = await fetch("/svg/colegio.svg", { headers: { Accept: "image/svg+xml" } });
        if (!response.ok) throw new Error(`No se pudo cargar el plano (${response.status}).`);
        const text = await response.text();
        const parsed = new DOMParser().parseFromString(text, "image/svg+xml");
        if (parsed.querySelector("parsererror")) throw new Error("El plano del colegio no tiene un formato SVG válido.");
        const svg = document.importNode(parsed.documentElement, true);
        const byCode = new Map(spaces.map(space => [spaceCode(space), space]).filter(([code]) => code));

        svg.querySelectorAll("[data-space-code]").forEach(group => {
            const code = group.dataset.spaceCode;
            const space = byCode.get(code);
            group.dataset.spaceId = space?.id || "";
            group.dataset.state = space?.estado || "NO_DISPONIBLE";
            group.classList.toggle("is-unconfigured", !space);
            const status = group.querySelector(".space-state");
            if (status) status.textContent = space ? stateLabel(space.estado) : "SIN CONFIGURAR";
            const initials = group.querySelector(".space-initials");
            if (initials) initials.textContent = space?.docente ? window.initials(space.docente) : "";
            if (initials && space?.docenteId) {
                initials.setAttribute("role", "button");
                initials.setAttribute("tabindex", "0");
                initials.setAttribute("aria-label", `Ver ficha de ${space.docente}`);
                initials.addEventListener("click", event => {
                    event.stopPropagation();
                    options.onTeacherClick?.(space.docenteId);
                });
                initials.addEventListener("keydown", event => {
                    if (event.key === "Enter" || event.key === " ") {
                        event.preventDefault();
                        event.stopPropagation();
                        options.onTeacherClick?.(space.docenteId);
                    }
                });
            }
            group.setAttribute("aria-label", space
                ? `${space.nombre}, ${stateLabel(space.estado)}${space.docente ? `, docente ${space.docente}` : ""}`
                : `${group.getAttribute("aria-label") || code}, sin configurar`);
            group.addEventListener("click", () => {
                if (space) options.onSpaceClick?.(space);
                else window.showToast?.("Este ambiente todavía no está configurado en el sistema.");
            });
            group.addEventListener("keydown", event => {
                if (event.key === "Enter" || event.key === " ") {
                    event.preventDefault();
                    group.click();
                }
            });
        });
        container.append(svg);
        return svg;
    }

    function stateLabel(state) {
        return ({
            LIBRE: "LIBRE",
            EN_CITA: "EN CITA",
            OCUPADO: "OCUPADO",
            NO_DISPONIBLE: "NO DISPONIBLE"
        })[state] || state;
    }

    window.renderSchoolMap = renderSchoolMap;
})();
