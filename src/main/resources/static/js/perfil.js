export function mount(root, context = {}) {
    const apiRequest = context.apiRequest || window.apiRequest;
    if (!root || !apiRequest) return () => {};

    const profileForm = root.querySelector("#profile-form");
    const passwordForm = root.querySelector("#password-form");
    const notice = root.querySelector("#profile-notice");
    if (!profileForm || !passwordForm || !notice) return () => {};

    const controller = new AbortController();
    const { signal } = controller;
    let noticeTimer;

    const request = (path, options = {}) => apiRequest(path, { ...options, signal });

    function showNotice(message, isError = false) {
        notice.textContent = message;
        notice.className = `alert ${isError ? "alert-error" : "alert-success"}`;
        notice.hidden = false;
        clearTimeout(noticeTimer);
        noticeTimer = setTimeout(() => { notice.hidden = true; }, 5000);
    }

    function fillProfile(profile) {
        root.querySelector("#profile-email").value = profile.email || "";
        root.querySelector("#profile-role").value = profile.role || "";
        root.querySelector("#profile-first").value = profile.firstName || "";
        root.querySelector("#profile-last").value = profile.lastName || "";
        root.querySelector("#profile-mother").value = profile.motherLastName || "";
        root.querySelector("#profile-phone").value = profile.phone || "";
        root.querySelector("#profile-document-type").value = profile.documentType || "";
        root.querySelector("#profile-document-number").value = profile.documentNumber || "";
    }

    profileForm.addEventListener("submit", async event => {
        event.preventDefault();
        const button = profileForm.querySelector("button[type=submit]");
        button.disabled = true;
        try {
            const profile = await request("/auth/perfil", {
                method: "PUT",
                body: JSON.stringify({
                    firstName: root.querySelector("#profile-first").value.trim(),
                    lastName: root.querySelector("#profile-last").value.trim(),
                    motherLastName: root.querySelector("#profile-mother").value.trim() || null,
                    phone: root.querySelector("#profile-phone").value.trim() || null,
                    documentType: root.querySelector("#profile-document-type").value || null,
                    documentNumber: root.querySelector("#profile-document-number").value.trim() || null
                })
            });
            fillProfile(profile);
            showNotice("Tus datos se actualizaron correctamente.");
        } catch (error) {
            if (!signal.aborted) showNotice(error.message, true);
        } finally {
            button.disabled = false;
        }
    }, { signal });

    passwordForm.addEventListener("submit", async event => {
        event.preventDefault();
        const currentPassword = root.querySelector("#currentPassword").value;
        const newPassword = root.querySelector("#newPassword").value;
        const confirmation = root.querySelector("#confirmPassword").value;
        if (newPassword !== confirmation) {
            showNotice("Las contraseñas nuevas no coinciden.", true);
            return;
        }
        const button = passwordForm.querySelector("button[type=submit]");
        button.disabled = true;
        try {
            const result = await request("/auth/cambiar-contrasena", {
                method: "POST",
                body: JSON.stringify({ currentPassword, newPassword })
            });
            passwordForm.reset();
            showNotice(result.message);
        } catch (error) {
            if (!signal.aborted) showNotice(error.message, true);
        } finally {
            button.disabled = false;
        }
    }, { signal });

    request("/auth/perfil")
        .then(fillProfile)
        .catch(error => {
            if (!signal.aborted) showNotice(error.message, true);
        })
        .finally(() => window.TalmoMotion?.enter(root));

    return () => {
        controller.abort();
        clearTimeout(noticeTimer);
        window.TalmoMotion?.destroy(root);
    };
}
