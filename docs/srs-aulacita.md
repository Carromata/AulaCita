# AulaCita — Especificación técnica, arquitectónica y funcional

Esta especificación define AulaCita como una aplicación empresarial con **Spring Boot 3**, Thymeleaf, Spring Security y SQL Server, con nueve módulos operativos, APIs REST y una interfaz Bento con SVG y GSAP 3.

Hay una limitación importante respecto de la referencia visual: intenté abrir Talmo Studio y las seis subvistas indicadas, pero el sitio no permitió recuperar su contenido. Por tanto, el documento toma como contrato visual los componentes y comportamientos que describiste; no afirma una inspección visual ni una equivalencia píxel a píxel ya comprobada. Esa fidelidad deberá validarse posteriormente con capturas o acceso al demo.

El stack de esta especificación sustituye las exploraciones anteriores con PHP, MySQL y Supabase: el destino de esta versión es exclusivamente `aulacitadb` en Microsoft SQL Server.

***

# 1. Arquitectura y flujo de datos end-to-end

## 1.1. Objetivo y alcance

AulaCita coordina el proceso:

```text
Identificación del usuario
    → consulta de disponibilidad
    → solicitud o registro de cita
    → confirmación
    → atención
    → asistencia
    → seguimiento e historial
    → indicadores institucionales
```

El sistema debe garantizar:

1. Que una cita pertenezca a un estudiante y a un apoderado relacionados.
2. Que quien opera tenga autorización sobre el registro.
3. Que el docente esté disponible.
4. Que no existan bloqueos o conflictos de agenda.
5. Que la ubicación física sea consistente cuando corresponda.
6. Que cada modificación relevante quede auditada.
7. Que una interacción visual no se considere persistida hasta recibir confirmación del servidor.

El navegador puede anticipar movimientos para mejorar la experiencia, pero nunca decide la disponibilidad definitiva.

## 1.2. Decisión arquitectónica

Se propone un monolito modular, no microservicios.

Motivos:

- La agenda requiere transacciones consistentes.
- La escala inicial es institucional.
- La autenticación por sesión encaja con Thymeleaf.
- Facilita despliegue, depuración y mantenimiento.
- Evita introducir mensajería y transacciones distribuidas sin necesidad.

Arquitectura híbrida:

- Spring MVC entrega las páginas HTML.
- Thymeleaf renderiza estructura, permisos visuales, datos iniciales y token CSRF.
- JavaScript consume APIs REST para filtros, gráficos, modales, drawer y operaciones interactivas.
- SSE distribuye notificaciones autorizadas de actualización.
- SQL Server conserva el estado definitivo.

No se requiere convertir el proyecto en una SPA.

## 1.3. Diagrama general

```mermaid
flowchart LR
    U[Usuario autenticado]

    subgraph FRONT[Frontend del navegador]
        HTML[HTML renderizado por Thymeleaf]
        JS[Cliente global apiRequest]
        UI[Bento Grid / SVG / Drawer / Modales]
        MOTION[TalmoMotion / GSAP 3]
        STORE[Estado efímero de la vista]
    end

    subgraph APP[Spring Boot 3]
        SEC[Spring Security\nSesión / CSRF / RBAC]
        MVC[Controllers MVC]
        REST[RestControllers / DTOs]
        VALID[Bean Validation]
        POLICY[Políticas de autorización y privacidad]
        SERVICE[Servicios de aplicación]
        DOMAIN[Reglas de agenda y estados]
        REPO[Repositorios JPA / consultas SQL]
        EVENTS[Eventos posteriores al commit]
        SSE[Canal SSE autorizado]
    end

    DB[(SQL Server\naulacitadb)]

    U --> HTML
    HTML --> UI
    UI --> JS
    UI --> MOTION
    JS --> SEC
    SEC --> REST
    SEC --> MVC
    MVC --> HTML
    REST --> VALID
    VALID --> POLICY
    POLICY --> SERVICE
    SERVICE --> DOMAIN
    SERVICE --> REPO
    REPO <--> DB
    SERVICE --> EVENTS
    EVENTS --> SSE
    SSE --> STORE
    STORE --> UI
    REST --> JS
    JS --> STORE
```

## 1.4. Organización del backend

```text
pe.edu.aulacita
├── AulaCitaApplication
├── config
│   ├── SecurityConfig
│   ├── JacksonConfig
│   ├── ClockConfig
│   └── WebConfig
├── shared
│   ├── api
│   ├── error
│   ├── audit
│   ├── security
│   ├── time
│   └── concurrency
├── identidad
│   ├── domain
│   ├── application
│   ├── infrastructure
│   └── web
├── agenda
│   ├── domain
│   ├── application
│   ├── infrastructure
│   └── web
├── escolar
├── espacios
├── seguimiento
├── equipo
├── reportes
└── dashboard
```

Reglas de dependencias:

- Los controladores no acceden directamente a repositorios.
- Los repositorios no contienen reglas de autorización.
- Las entidades JPA no se devuelven directamente en JSON.
- Los servicios coordinan transacciones.
- Las reglas de conflictos se centralizan en agenda.
- Las consultas analíticas devuelven proyecciones, no grafos completos de entidades.

## 1.5. Estructura del frontend

```text
src/main/resources
├── templates
│   ├── layout
│   │   ├── base.html
│   │   ├── topbar.html
│   │   ├── navigation.html
│   │   ├── drawer.html
│   │   └── notifications.html
│   ├── auth
│   ├── resumen
│   ├── planificador
│   ├── mapa
│   ├── calendario
│   ├── citas
│   ├── seguimiento
│   ├── gestion
│   ├── equipo
│   └── reportes
└── static
    ├── css
    │   ├── tokens.css
    │   ├── layout.css
    │   ├── components.css
    │   └── modules
    ├── js
    │   ├── core
    │   │   ├── api.js
    │   │   ├── time.js
    │   │   ├── blocks.js
    │   │   ├── drawer.js
    │   │   ├── motion.js
    │   │   └── bootstrap.js
    │   └── modules
    └── svg
        ├── icons.svg
        └── colegio.svg
```

Cada módulo debe exportar:

```javascript
mount(root, context) => Promise<cleanupFunction>
```

La función de limpieza elimina:

- Listeners.
- Suscripciones.
- Temporizadores.
- Solicitudes pendientes.
- Instancias de arrastre.
- Animaciones y referencias DOM.

## 1.6. Modelo de datos: base existente y ampliaciones necesarias

Las doce tablas indicadas son el núcleo inicial:

```text
Usuario
Rol
Docente
Apoderado
Estudiante
EstudianteApoderado
DisponibilidadDocente
BloqueoDocente
Cita
EstadoCita
HistorialCita
AsistenciaCita
```

Sin embargo, no son suficientes para implementar honestamente los nueve módulos descritos.

### Ampliaciones obligatorias

| Entidad | Necesidad |
|---|---|
| `GradoSeccion` | Gestión Escolar y filtros por nivel. Ya figuraba en el modelo anterior. |
| `Espacio` | Aulas, tutoría, dirección, secretaría y sala virtual. |
| `AsignacionEspacioDocente` | Determinar qué docente ocupa o atiende en un espacio durante un intervalo. |
| `CasoSeguimiento` | Seguimiento institucional de un caso, independiente de una cita concreta. |
| `NotaCaso` | Registro protegido de actuaciones del caso. |
| `SolicitudIdempotente` | Evitar duplicados al reenviar comandos. |
| `EventoCalendario` | Eventos que no son citas: plazos, reuniones o actividades. |

La bandeja de notificaciones y las preferencias persistentes pueden añadirse posteriormente. Dark Mode no necesita una tabla en esta versión.

### Campos críticos de `Cita`

```text
IdCita
CodigoCita
IdEstudianteApoderado
IdDocente
IdEstadoCita
IdEspacio nullable
Fecha
HoraInicio
HoraFin
Modalidad
LugarOEnlace
Motivo
ComentarioAdicional
RegistradoPorIdUsuario
FechaRegistro
FechaActualizacion
FechaCancelacion
MotivoCancelacion
CanceladoPorIdUsuario
Version
```

Decisión de concurrencia:

- `Version`: `BIGINT NOT NULL`, gestionado con `@Version`.
- Si existe `VersionFila ROWVERSION`, conservarlo solo si tiene una finalidad explícita.
- No mapear automáticamente el `rowversion` binario existente como si fuera un `Long`.
- No mantener dos mecanismos de versión contradictorios.

### Estados canónicos de cita

No depender de IDs numéricos fijos.

Agregar un código estable a `EstadoCita`:

```text
PENDIENTE
CONFIRMADA
EN_ATENCION
COMPLETADA
CANCELADA
NO_ASISTIO
```

Transiciones:

```mermaid
stateDiagram-v2
    [*] --> PENDIENTE
    PENDIENTE --> CONFIRMADA
    PENDIENTE --> CANCELADA
    CONFIRMADA --> EN_ATENCION
    CONFIRMADA --> CANCELADA
    CONFIRMADA --> NO_ASISTIO
    EN_ATENCION --> COMPLETADA
```

Reglas:

- Reprogramar no crea automáticamente un nuevo estado.
- Una reprogramación conserva `PENDIENTE` o `CONFIRMADA`, según el permiso y la política.
- Las citas terminales no se arrastran ni cambian de duración.
- Reabrir una cita terminal no forma parte del CRUD ordinario: requiere operación administrativa específica y auditoría.

## 1.7. Reglas temporales y de disponibilidad

### Convenciones

- Zona de negocio: `America/Lima`.
- Fecha de agenda: `LocalDate`.
- Hora de agenda: `LocalTime`.
- Auditoría: `Instant` en Java y `datetimeoffset` normalizado a UTC.
- API: timestamps ISO 8601 con offset.
- Formato visible: español.
- Inicio y fin deben ser múltiplos de 15 minutos.
- La ventana visible inicial es `08:00–19:00`; no sustituye la configuración del horario operativo.

### Intervalos

Todos los intervalos son semiabiertos:

```text
[inicio, fin)
```

Por tanto:

```text
09:00–09:30 y 09:30–10:00 no se solapan.
```

Condición de solapamiento:

```text
existente.inicio < nuevo.fin
AND existente.fin > nuevo.inicio
```

### Validaciones de una cita

1. Inicio anterior a fin.
2. Duración permitida.
3. Alineación a 15 minutos.
4. Fecha habilitada.
5. Disponibilidad docente vigente.
6. Sin bloqueo docente.
7. Sin otra cita activa del mismo docente.
8. Sin otra cita activa del estudiante.
9. Sin conflicto del apoderado.
10. Espacio físico compatible y disponible.
11. Relación estudiante–apoderado activa y autorizada.
12. Permiso del actor.
13. Versión vigente.
14. Estado compatible con la operación.

La verificación visual previa es orientativa. La verificación transaccional es definitiva.

## 1.8. Concurrencia: evitar doble reserva

Dos peticiones simultáneas pueden superar una consulta de disponibilidad si solo se hace:

```text
consultar → no hay conflicto → insertar
```

Se especifica una transacción con bloqueo lógico por recurso y fecha:

```text
agenda:docente:{id}:{fecha}
agenda:estudiante:{id}:{fecha}
agenda:apoderado:{id}:{fecha}
agenda:espacio:{id}:{fecha}
```

Dentro de `@Transactional`:

1. Determinar todos los recursos afectados.
2. Ordenar las claves lexicográficamente.
3. Adquirir bloqueos exclusivos.
4. Comprobar su resultado.
5. Releer versiones y disponibilidad.
6. Escribir cambios e historial.
7. Confirmar.
8. Publicar notificaciones después del commit.

En SQL Server se puede implementar con `sp_getapplock` y `LockOwner='Transaction'`; Microsoft exige ejecutar esa modalidad dentro de una transacción. [learn.microsoft](https://learn.microsoft.com/en-us/sql/relational-databases/system-stored-procedures/sp-getapplock-transact-sql?view=fabric)

Todos los escritores de disponibilidad, bloqueos, asignaciones y citas deben respetar el mismo protocolo. Si existen otros sistemas que escriben directamente, se debe restringir esa escritura o hacer cumplir las reglas mediante una interfaz transaccional común.

## 1.9. Secuencia: agendar cita

```mermaid
sequenceDiagram
    actor U as Usuario
    participant V as Vista Thymeleaf/JS
    participant S as Spring Security
    participant A as CitasRestController
    participant P as PoliticaAcceso
    participant C as AgendaService
    participant DB as SQL Server
    participant E as Eventos/SSE

    U->>V: Completa formulario
    V->>V: Validación de formato
    V->>S: POST /api/citas + CSRF + Idempotency-Key
    S->>S: Autenticar sesión y verificar CSRF
    S->>A: Request autenticado
    A->>P: Autorizar actor y relación familiar
    P-->>A: Permitido
    A->>C: Crear comando validado
    C->>DB: BEGIN + bloqueos de recursos/fecha
    C->>DB: Releer disponibilidad, bloqueos y conflictos

    alt Sin conflictos
        C->>DB: INSERT Cita + Historial + idempotencia
        C->>DB: COMMIT
        C->>E: Evento posterior al commit
        C-->>A: CitaDto
        A-->>V: 201 + Location + ETag
        V->>V: Actualizar widgets y mostrar confirmación
        E-->>V: Invalidar proyecciones autorizadas
    else Existe conflicto
        C->>DB: ROLLBACK
        A-->>V: 409 HORARIO_NO_DISPONIBLE
        V->>V: Mantener formulario y mostrar alternativas
    end
```

## 1.10. Secuencia: drag & drop y reprogramación en cadena

```mermaid
sequenceDiagram
    actor U as Operador
    participant UI as Timeline
    participant API as REST
    participant AG as AgendaService
    participant DB as SQL Server
    participant EV as SSE

    U->>UI: Arrastra bloque
    UI->>UI: Ajustar a intervalos de 15 min
    UI->>API: POST /api/planificador/simulaciones
    API->>AG: Simular sin escribir
    AG-->>UI: Plan con versiones y advertencias
    UI->>U: Mostrar movimiento y citas afectadas

    alt Operador confirma
        UI->>API: POST /api/planificador/reprogramaciones
        API->>AG: Aplicar plan autorizado
        AG->>DB: BEGIN + bloqueos ordenados
        AG->>DB: Revalidar versiones y conflictos

        alt Todo válido
            AG->>DB: Actualizar todas las citas + historial
            AG->>DB: COMMIT
            AG->>EV: Publicar IDs afectados
            API-->>UI: 200 con cambios definitivos
            UI->>UI: Animar posiciones confirmadas
        else Plan obsoleto o conflicto
            AG->>DB: ROLLBACK
            API-->>UI: 409 PLAN_OBSOLETO
            UI->>UI: Revertir preview y recargar agenda
        end
    else Cancela
        UI->>UI: Restaurar posiciones originales
    end
```

Una simulación no reserva espacios. Aunque el plan no haya expirado, el servidor debe revalidarlo.

## 1.11. Secuencia: mapa 2D y drawer

```mermaid
sequenceDiagram
    actor U as Usuario
    participant SVG as Plano SVG
    participant D as TalmoDrawer
    participant API as Mapa2dRestController
    participant POL as PoliticaAcceso
    participant DB as SQL Server

    U->>SVG: Clic o Enter en espacio/docente
    SVG->>D: open(tipo, id)
    D->>D: Mostrar skeleton y guardar foco
    D->>API: GET ficha contextual
    API->>POL: Aplicar alcance y campos permitidos
    POL->>DB: Consultar asignación, agenda y ocupación
    DB-->>API: Proyección autorizada
    API-->>D: Datos + acciones permitidas + versiones
    D->>D: Renderizar ficha y animar entrada

    U->>D: Desplazar cita +15 min
    D->>API: PATCH /api/citas/{id}/horario
    API->>API: Ejecutar reglas de agenda
    API-->>D: Resultado confirmado o conflicto
    D->>SVG: Invalidar ocupación y refrescar ficha

    U->>D: Escape o botón cerrar
    D->>D: Animar salida, limpiar y restaurar foco
```

***

# 2. Matriz de mapeo Talmo → AulaCita

## 2.1. Sistema visual común

Los siguientes valores son requisitos del producto, no medidas verificadas del demo.

```css
:root {
  --canvas: #F3F2EE;
  --surface: #F8FAFC;
  --surface-raised: #FFFFFF;

  --text: #0F172A;
  --text-muted: #475569;

  --navy: #0F172A;
  --navy-soft: #1E293B;
  --primary: #2563EB;
  --success: #10B981;

  --warning: #D97706;
  --danger: #DC2626;

  --border: #CBD5E1;
  --radius-card: 20px;
  --radius-control: 12px;
  --drawer-width: 480px;
}

[data-theme="dark"] {
  --canvas: #0B1120;
  --surface: #0F172A;
  --surface-raised: #1E293B;
  --text: #F8FAFC;
  --text-muted: #CBD5E1;
  --border: #334155;
}
```

Reglas comunes:

- Tarjetas Bento con `border-radius:20px`.
- Borde sutil de `1px solid`.
- Barra superior flotante tipo cápsula.
- Iconografía SVG lineal.
- Menú activo identificable sin depender solo del color.
- Modales para confirmaciones o formularios breves.
- Drawer derecho para contexto y edición.
- Skeleton, vacío, error, cargando y contenido en todos los widgets.
- Dark Mode persistido en `localStorage` con fallback si el almacenamiento falla.
- Primera preferencia: elección guardada; si no existe, preferencia del sistema.
- La inicialización del tema ocurre antes del primer pintado útil.

## 2.2. Mapeo de los nueve módulos

| AulaCita | Referencia solicitada | Adaptación funcional |
|---|---|---|
| 01. Resumen | Studio | Visión diaria de citas, carga, siguiente atención y mapa. |
| 02. Planificador | Planner | Agenda semanal y reprogramación transaccional. |
| 03. Mapa 2D | Plano arquitectónico | Ocupación y atención por espacios del colegio. |
| 04. Calendario | Calendar | Mes, eventos, citas y próximos plazos. |
| 05. Citas | Vista de gestión adaptada | Operación completa y trazabilidad. |
| 06. Seguimiento | Tasks | Kanban de atención y expedientes relacionados. |
| 07. Gestión Escolar | Projects | Grados/secciones, estudiantes y apoderados. |
| 08. Equipo | Team | Directorio y capacidad docente. |
| 09. Reportes | Reports | Analítica, comparación temporal y exportación. |

## 2.3. Módulo 01 — Resumen

Ruta MVC:

```text
/resumen
```

### Cuatro KPIs

| KPI | Definición |
|---|---|
| Citas del día | Citas del alcance autorizado para la fecha seleccionada. |
| Confirmadas | Citas en estado `CONFIRMADA`. |
| Asistencia | Asistencias positivas / registros de asistencia cerrados. |
| Ocupación | Minutos reservados / minutos efectivamente disponibles. |

El primer KPI incorpora sparkline SVG de los últimos siete días.

Reglas analíticas:

- Denominador cero devuelve `null`, no `0%` engañoso.
- Mostrar “Sin base de cálculo”.
- No mezclar cifras institucionales con cifras personales.
- El frontend no recalcula indicadores con subconjuntos paginados.

### Timeline `08:00–19:00`

- Escala inicial de 15 minutos.
- Marcadores de hora.
- Bloques con inicio, duración y estado.
- Arrastre horizontal o vertical según variante responsive.
- Tooltip accesible.
- Línea de hora actual.
- Intervalos no disponibles identificados visualmente.
- Cambios persistidos mediante el servicio común de agenda.

### Tarjeta “Siguiente cita”

Acciones:

- `+15 min`: ampliar la duración 15 minutos, no desplazar el inicio.
- `Abrir`: abrir detalle en drawer.
- `Más tarde`: ocultar temporalmente la tarjeta para ese usuario, sin reprogramar la cita.

Si no hay siguiente cita:

```text
No tienes citas pendientes para este periodo.
```

### Progreso y curva doble SVG

- Curva principal: evolución del periodo actual.
- Curva secundaria: periodo comparable.
- Leyenda y tabla accesible.
- Cada porcentaje declara su numerador y denominador.

### Carga docente

Los puntos `•••••○` representan seis segmentos de capacidad.

- Se deriva del porcentaje calculado por backend.
- Tooltip con minutos disponibles, ocupados y porcentaje.
- No utilizar seis puntos como indicador de número de citas.

### Mapa reducido

- Vista simplificada del plano.
- Clic abre Mapa 2D conservando fecha y espacio.
- Sin datos de estudiantes en tooltips públicos del mapa.

## 2.4. Módulo 02 — Planificador

Ruta:

```text
/planificador
```

Componentes:

- Franja `Lun–Vie`.
- Fecha activa.
- Filtros por área operativa.
- Timeline por docente.
- Día en números.
- Docentes con espacio libre.
- Flechas de desplazamiento.
- Simulación de reprogramación encadenada.

Distinción de filtros:

```text
Primaria y Secundaria = niveles educativos.
Dirección = área operativa.
```

No se debe guardar `Dirección` dentro de un campo que solo representa niveles académicos.

### Reprogramación encadenada

Modos:

1. `INDIVIDUAL`: solo mueve la cita seleccionada.
2. `CADENA_POSTERIOR`: desplaza las citas posteriores que colisionan.
3. `BLOQUE_SELECCIONADO`: mueve una selección explícita.

Reglas:

- No afectar citas terminales.
- No modificar citas fuera del alcance del actor.
- Respetar disponibilidad, bloqueos, espacio, estudiante y apoderado.
- Mostrar todos los afectados antes de confirmar.
- Confirmación atómica: todas se aplican o ninguna.
- Límite inicial configurable: 20 citas por operación.
- Ninguna flecha ejecuta una cascada invisible.

## 2.5. Módulo 03 — Mapa 2D

Ruta:

```text
/mapa-2d
```

### Espacios iniciales

```text
Pabellón Primaria
  Aula 101
  Aula 102
  Aula 103
  Aula 104

Pabellón Secundaria
  Aula 201
  Aula 202
  Aula 203
  Aula 204

Sala de Tutoría
Dirección
Secretaría
Sala Virtual
```

El plano es un diseño configurable. No debe presentarse como distribución real del colegio sin verificación.

### SVG

Cada espacio debe tener un identificador estable:

```html
<g
  data-space-id="12"
  data-space-code="AULA_101"
  role="button"
  tabindex="0"
  aria-label="Aula 101. Libre">
</g>
```

No insertar SVG recibido del usuario mediante `innerHTML`.

### Estados

| Estado | Significado |
|---|---|
| `LIBRE` | Espacio habilitado y sin ocupación en el instante consultado. |
| `EN_CITA` | Hay una cita en atención vinculada a ese espacio. |
| `OCUPADO` | Asignación, bloqueo o reserva activa impide usarlo. |
| `NO_DISPONIBLE` | Espacio deshabilitado o no operativo. |

“Libre” no significa automáticamente “docente disponible”.

La Sala Virtual es una entidad lógica: no representa ocupación física y puede tener capacidad configurable.

### Drawer derecho

Contenido:

1. Espacio.
2. Docente o docentes asignados.
3. Estado derivado.
4. Citas del día autorizadas.
5. Disponibilidad.
6. Acciones permitidas.
7. Historial mínimo de la cita seleccionada.

Semántica de botones:

| Botón | Operación |
|---|---|
| `< 15m` | Desplazar inicio y fin 15 minutos antes. |
| `15m >` | Desplazar inicio y fin 15 minutos después. |
| `-15m` | Reducir duración manteniendo inicio. |
| `+15m` | Ampliar duración manteniendo inicio. |
| Selector de estado | Ejecutar transición permitida. |
| `+ Agendar cita` | Abrir formulario contextualizado. |

Los botones se deshabilitan mientras exista una operación pendiente.

## 2.6. Módulo 04 — Calendario

Ruta:

```text
/calendario
```

Funciones:

- Vista mensual.
- Inicio de semana en lunes.
- Navegación anterior, siguiente y hoy.
- Filtros por modalidad, docente, estado y alcance.
- Panel Hoy.
- Próximos plazos.
- Modal “Nuevo evento / cita”.

Separación de entidades:

- Una cita usa `Cita`.
- Un evento institucional usa `EventoCalendario`.
- Un plazo de seguimiento deriva de `CasoSeguimiento`.

No crear citas ficticias para simular reuniones generales.

## 2.7. Módulo 05 — Citas

Ruta:

```text
/citas
```

Vistas:

- Tabla paginada.
- Detalle en drawer.
- Formulario de creación.
- Reprogramación.
- Registro de asistencia.
- Cancelación con motivo.
- Historial.

Filtros:

```text
Fecha desde/hasta
Estado
Docente
Estudiante
Apoderado
Modalidad
Nivel
Espacio
Texto
```

El backend aplica los filtros y el alcance. No descargar todas las citas para filtrarlas en el navegador.

## 2.8. Módulo 06 — Seguimiento

Ruta:

```text
/seguimiento
```

Kanban:

```text
Por confirmar → Confirmada → En atención → Completada
```

Correspondencia:

| Columna | Estado |
|---|---|
| Por confirmar | `PENDIENTE` |
| Confirmada | `CONFIRMADA` |
| En atención | `EN_ATENCION` |
| Completada | `COMPLETADA` |

Las citas canceladas y con inasistencia se consultan mediante filtros o lista; no se colocan artificialmente en una de las cuatro columnas.

El Kanban de citas y los expedientes son conceptos distintos:

- La tarjeta representa una cita.
- El caso agrupa actuaciones relacionadas con un estudiante.
- Las notas del caso tienen permisos más restrictivos que el estado de una cita.
- No se permite mostrar notas sensibles en previews o notificaciones SSE.

Cambiar de columna ejecuta la misma transición del módulo Citas.

## 2.9. Módulo 07 — Gestión Escolar

Ruta:

```text
/gestion-escolar
```

Submódulos:

- Grados y secciones.
- Estudiantes.
- Apoderados.
- Relaciones estudiante–apoderado.

Tarjetas Bento:

- Total de estudiantes.
- Estudiantes con apoderado principal.
- Relaciones verificadas.
- Distribución por nivel.

Anillos:

```text
Porcentaje con responsable principal =
estudiantes activos con relación principal activa /
estudiantes activos.
```

No usar porcentajes decorativos.

CRUD:

- Crear.
- Consultar.
- Actualizar con versión.
- Desactivar.
- Reactivar cuando corresponda.

No borrar físicamente un estudiante con citas o historial.

## 2.10. Módulo 08 — Equipo

Ruta:

```text
/equipo
```

Directorio:

- Docentes.
- Secretaría.
- Dirección.
- Administradores autorizados.

Métricas de docentes:

- Minutos disponibles.
- Minutos reservados.
- Citas atendidas.
- Asistencia.
- Próximo espacio libre.

Pestaña Capacidad:

- Horas habilitadas.
- Bloqueos.
- Reservas.
- Capacidad restante.
- Comparación semanal.

Los administrativos no reciben una “carga docente” ficticia: su tarjeta usa métricas compatibles con su función.

## 2.11. Módulo 09 — Reportes

Ruta:

```text
/reportes
```

Pestañas:

1. Actividad.
2. Asistencia.
3. Capacidad.
4. Docentes.
5. Seguimiento.

Componentes:

- Selector 6/12 semanas.
- Área SVG continua.
- Línea comparativa punteada.
- Barras semanales.
- Tabla paginada de rendimiento.
- Exportación CSV.

Reglas:

- Ejes y leyendas explícitos.
- El suavizado de curvas es presentación; no modifica valores.
- Tooltips muestran valores reales.
- Tabla accesible con los mismos datos.
- CSV utiliza exactamente filtros y permisos de la consulta.
- Neutralizar celdas que puedan interpretarse como fórmulas de hoja de cálculo.
- No exportar notas confidenciales de casos por defecto.

***

# 3. Requisitos funcionales y no funcionales

## 3.1. Requisitos funcionales por módulo

| Código | Requisito verificable |
|---|---|
| RF-RES-01 | Consultar los cuatro KPIs con fecha, alcance y denominadores. |
| RF-RES-02 | Mostrar timeline y siguiente cita sincronizados. |
| RF-RES-03 | Abrir detalle y ejecutar acciones autorizadas desde tarjetas. |
| RF-PLA-01 | Consultar cinco días laborables y disponibilidad docente. |
| RF-PLA-02 | Simular desplazamientos en pasos de 15 minutos. |
| RF-PLA-03 | Aplicar reprogramaciones encadenadas de manera atómica. |
| RF-MAP-01 | Representar todos los espacios configurados. |
| RF-MAP-02 | Calcular ocupación para un instante y fecha. |
| RF-MAP-03 | Abrir drawer por espacio o docente con información filtrada. |
| RF-MAP-04 | Gestionar asignaciones temporales de espacios. |
| RF-CAL-01 | Mostrar citas, eventos y plazos diferenciados. |
| RF-CAL-02 | Crear y editar eventos según rol. |
| RF-CAL-03 | Crear una cita desde una fecha seleccionada. |
| RF-CIT-01 | Crear solicitudes o citas según permisos. |
| RF-CIT-02 | Confirmar y reprogramar respetando agenda. |
| RF-CIT-03 | Cancelar con motivo y auditoría. |
| RF-CIT-04 | Registrar asistencia una sola vez por cita, con corrección auditada. |
| RF-CIT-05 | Consultar historial cronológico autorizado. |
| RF-SEG-01 | Mostrar Kanban y lista con el mismo universo filtrado. |
| RF-SEG-02 | Validar las transiciones de estado en servidor. |
| RF-SEG-03 | Abrir, asignar, actualizar y cerrar casos. |
| RF-SEG-04 | Registrar notas con alcance confidencial. |
| RF-GES-01 | Administrar grados/secciones y estudiantes. |
| RF-GES-02 | Administrar apoderados y relaciones familiares. |
| RF-GES-03 | Garantizar un principal activo por estudiante. |
| RF-EQU-01 | Consultar directorio autorizado. |
| RF-EQU-02 | Gestionar disponibilidad y bloqueos propios o delegados. |
| RF-EQU-03 | Calcular capacidad efectiva sin contar intervalos superpuestos dos veces. |
| RF-REP-01 | Comparar 6/12 semanas contra el periodo precedente equivalente. |
| RF-REP-02 | Generar series, barras y rendimiento con filtros homogéneos. |
| RF-REP-03 | Exportar CSV auditado y protegido por alcance. |
| RF-TRA-01 | Actualizar vistas tras commit sin revelar datos fuera del alcance. |
| RF-TRA-02 | Evitar duplicados mediante claves de idempotencia. |
| RF-TRA-03 | Detectar conflictos de versión y permitir recuperación sin pérdida silenciosa. |

## 3.2. Matriz de permisos

Leyenda:

- `I`: institucional.
- `P`: propio.
- `V`: vinculado a estudiantes/casos autorizados.
- `A`: administración.
- `—`: denegado.

| Acción | Administrador | Secretaria | Director | Docente | Apoderado |
|---|---:|---:|---:|---:|---:|
| Ver resumen | I | I | I | P | V |
| Ver agenda detallada | I | I | I | P | V |
| Crear cita | I | I | I | P | Solicitud V |
| Confirmar cita | I | I | I | P | — |
| Reprogramar cita | I | I | I | P | Solicitar cambio V |
| Reprogramar en cadena | I | I | — | — | — |
| Cancelar | I | I | I | P | V con condiciones |
| Registrar asistencia | I | I | I | P | — |
| Ver mapa operativo | I | I | I | P/restringido | Solo espacios y opciones V |
| Editar espacios/asignaciones | A | Operación delegada | Consulta | — | — |
| Editar disponibilidad | I | Delegada | Consulta | P | — |
| Crear bloqueos | I | Delegada | I | P | — |
| Gestionar estudiantes/apoderados | A | I | Consulta | V limitada | Perfil P limitado |
| Gestionar usuarios y roles | A | — | — | — | — |
| Ver casos | Asignación explícita | Metadatos autorizados | I autorizada | Asignados | Solo información compartida |
| Ver notas confidenciales | Asignación explícita | — | Autorizadas | Asignadas | — |
| Ver reportes | I | Operativos | I | P | — |
| Exportar CSV | I | Operativo | I | P | — |

Reglas importantes:

- Ser administrador técnico no concede automáticamente acceso a todas las notas sensibles.
- El alcance se valida por registro y por campo.
- Ocultar un botón no es autorización.
- Un `docenteId` enviado en query no permite cambiar el alcance del usuario.
- Los apoderados no pueden atribuirse relaciones familiares mediante edición libre.
- La cancelación por apoderado se limita a citas vinculadas no iniciadas y respeta un corte configurable.

## 3.3. Requisitos no funcionales

### RNF-SEG — Seguridad

1. Spring Security basado en sesión.
2. RBAC con comprobaciones adicionales por recurso.
3. CSRF activo.
4. Cookies `HttpOnly`, `Secure` en HTTPS y `SameSite` apropiado.
5. Contraseñas con `PasswordEncoder`; nunca texto plano.
6. Protección contra asignación masiva mediante DTOs.
7. Consultas parametrizadas.
8. Logs sin motivos sensibles, contraseñas ni tokens.
9. Auditoría de modificaciones, exportaciones y accesos administrativos.
10. Respuestas API `401/403` en JSON, no páginas HTML de login.

Spring Security documenta el uso de meta-tags para exponer el token CSRF a JavaScript en aplicaciones multipágina, que encaja con esta arquitectura Thymeleaf. [docs.spring](https://docs.spring.io/spring-security/reference/servlet/exploits/csrf.html)

### RNF-REN — Rendimiento

Objetivos iniciales de aceptación, sujetos a medición en un entorno representativo:

| Operación | Objetivo |
|---|---|
| Lecturas de agenda | p95 ≤ 800 ms |
| Escritura de una cita | p95 ≤ 1.2 s |
| Dashboard agregado | p95 ≤ 1.5 s |
| Refresco de mapa | p95 ≤ 800 ms |
| Reflejo de evento SSE | p95 ≤ 3 s desde commit |
| CSV de hasta 10 000 filas | ≤ 10 s o convertir a trabajo asíncrono |

Condiciones de prueba:

- 100 sesiones concurrentes.
- Al menos 100 000 citas históricas.
- Paginación y filtros activos.
- Medición separada de red, backend y renderizado.

No se consideran garantías de infraestructura.

### RNF-UX — Interacción y accesibilidad

- Navegación completa por teclado.
- Alternativa a drag & drop con botones y formulario.
- Foco visible.
- Escape cierra drawer/modal salvo confirmación pendiente.
- Restauración de foco.
- No comunicar estados solo con color.
- Objetivos táctiles suficientes.
- Gráficos con descripción y tabla alternativa.
- Respeto de `prefers-reduced-motion`.

### RNF-ANI — GSAP

- Entrada de vista: 180–320 ms.
- Salida: 100–180 ms.
- Drawer: 220–320 ms.
- Interacción de tarjeta: 120–180 ms.
- No `repeat:-1` en elementos informativos.
- No animar continuamente KPIs, mapa o contadores.
- Animar preferentemente `transform` y `opacity`.
- Si falla el CDN, la aplicación sigue siendo utilizable.
- Limpiar contextos al abandonar una vista.

GSAP ofrece `matchMedia()` para adaptar animaciones a preferencias como reducción de movimiento y revertirlas al cambiar el contexto. [gsap](https://www.gsap.com/docs/v3/GSAP/gsap.matchMedia()/)

### RNF-DAT — Integridad

- Transacciones para agenda.
- Control de versión.
- Idempotencia en comandos.
- Auditoría inmutable de hechos.
- Cancelación lógica.
- Sin borrados en cascada de historial.

### RNF-OBS — Operación

- `traceId` en errores.
- Métricas por endpoint.
- Monitorización de bloqueos y tiempos de espera.
- Health checks sin exponer secretos.
- Respaldos y restauración probada.
- Migraciones versionadas.
- `spring.jpa.hibernate.ddl-auto=validate` fuera de pruebas específicas.

***

# 4. Contratos REST e integración frontend–backend

## 4.1. Convenciones de API

Base:

```text
/api
```

Formato:

- JSON UTF-8.
- Propiedades `camelCase`.
- IDs serializados como strings.
- Fechas: `YYYY-MM-DD`.
- Horas: `HH:mm`.
- Timestamps: ISO 8601.
- Porcentajes: `0–100` o `null`.
- Dinero, si se incorpora: decimal exacto, no punto flotante.
- Paginación desde página `0`.
- `size` predeterminado `20`, máximo `100`.

Los identificadores son strings para evitar pérdida de precisión en JavaScript cuando se utilizan `BIGINT`.

### Respuesta satisfactoria

```json
{
  "data": {
    "id": "145",
    "estado": "CONFIRMADA",
    "version": 4
  },
  "meta": {
    "traceId": "d82f7bb4",
    "generatedAt": "2026-11-24T20:29:00Z",
    "zone": "America/Lima"
  }
}
```

Paginación:

```json
{
  "data": {
    "items": [],
    "page": 0,
    "size": 20,
    "totalElements": 0,
    "totalPages": 0
  },
  "meta": {
    "traceId": "d82f7bb4",
    "generatedAt": "2026-11-24T20:29:00Z",
    "zone": "America/Lima"
  }
}
```

### Error

`Content-Type: application/problem+json`

```json
{
  "type": "urn:aulacita:problem:horario-no-disponible",
  "title": "Horario no disponible",
  "status": 409,
  "detail": "El recurso ya no está disponible para ese intervalo.",
  "instance": "/api/citas/145/horario",
  "code": "HORARIO_NO_DISPONIBLE",
  "traceId": "d82f7bb4",
  "fieldErrors": [],
  "conflicts": [
    {
      "resourceType": "DOCENTE",
      "resourceId": "18",
      "fecha": "2026-11-25",
      "horaInicio": "09:00",
      "horaFin": "09:30"
    }
  ]
}
```

No incluir nombres o detalles de otras familias al explicar un conflicto.

### Códigos HTTP

| Código | Uso |
|---|---|
| `200` | Lectura o modificación satisfactoria. |
| `201` | Recurso creado; incluir `Location`. |
| `204` | Comando sin cuerpo de respuesta. |
| `400` | JSON o parámetros mal formados. |
| `401` | Sesión ausente/expirada. |
| `403` | CSRF inválido o permiso denegado, con códigos distintos. |
| `404` | Recurso inexistente o no visible según política. |
| `409` | Conflicto de agenda, estado o unicidad. |
| `412` | `If-Match` obsoleto. |
| `422` | Validación de negocio o campos. |
| `428` | Falta precondición de versión requerida. |
| `429` | Límite de solicitudes. |
| `503` | Dependencia temporalmente no disponible. |

## 4.2. Tipos de respuesta canónicos

Las siguientes interfaces describen exactamente el contenido de `data`. No son entidades JPA.

```typescript
type Id = string;
type DateISO = string;
type TimeHHmm = string;
type InstantISO = string;

type Estado =
  | "PENDIENTE"
  | "CONFIRMADA"
  | "EN_ATENCION"
  | "COMPLETADA"
  | "CANCELADA"
  | "NO_ASISTIO";

type Modalidad = "PRESENCIAL" | "VIRTUAL";

type EstadoEspacio =
  | "LIBRE"
  | "EN_CITA"
  | "OCUPADO"
  | "NO_DISPONIBLE";

interface Ref {
  id: Id;
  nombre: string;
}

interface Page<T> {
  items: T[];
  page: number;
  size: number;
  totalElements: number;
  totalPages: number;
}

interface Punto {
  x: string;
  y: number | null;
}

interface Kpi {
  codigo: string;
  etiqueta: string;
  valor: number | null;
  unidad: "CITAS" | "PORCENTAJE" | "MINUTOS";
  numerador: number | null;
  denominador: number | null;
  variacionPorcentual: number | null;
  serie: Punto[];
}

interface CitaCard {
  id: Id;
  codigo: string;
  fecha: DateISO;
  horaInicio: TimeHHmm;
  horaFin: TimeHHmm;
  estado: Estado;
  modalidad: Modalidad;
  docente: Ref;
  estudiante: Ref | null;
  espacio: Ref | null;
  version: number;
  accionesPermitidas: string[];
}

interface CitaDetalle extends CitaCard {
  apoderado: Ref | null;
  motivo: string | null;
  comentarioAdicional: string | null;
  lugarOEnlace: string | null;
  fechaRegistro: InstantISO;
  fechaActualizacion: InstantISO | null;
}

interface CapacidadDocente {
  docente: Ref;
  minutosDisponibles: number;
  minutosReservados: number;
  minutosLibres: number;
  ocupacionPorcentual: number | null;
  segmentosOcupados: number;
  siguienteHueco: {
    fecha: DateISO;
    horaInicio: TimeHHmm;
    horaFin: TimeHHmm;
  } | null;
}

interface EspacioEstado {
  id: Id;
  codigo: string;
  nombre: string;
  tipo: "AULA" | "TUTORIA" | "DIRECCION" | "SECRETARIA" | "VIRTUAL";
  estado: EstadoEspacio;
  docentes: Ref[];
  accionesPermitidas: string[];
}

interface HistorialItem {
  id: Id;
  tipo: string;
  estadoAnterior: Estado | null;
  estadoNuevo: Estado | null;
  autor: Ref;
  observacion: string | null;
  fechaRegistro: InstantISO;
}
```

Los `null` son deliberados: un usuario puede tener autorización para ver un bloque ocupado sin conocer estudiante, apoderado o motivo.

## 4.3. Contrato de los nueve agregados

```typescript
interface ResumenData {
  fecha: DateISO;
  alcance: "INSTITUCIONAL" | "PROPIO" | "VINCULADO";
  kpis: Kpi[];
  timeline: CitaCard[];
  siguienteCita: CitaCard | null;
  progreso: {
    actual: Punto[];
    comparativa: Punto[];
  };
  cargaDocente: CapacidadDocente[];
  mapa: EspacioEstado[];
}

interface PlanificadorData {
  desde: DateISO;
  hasta: DateISO;
  pasoMinutos: 15;
  dias: {
    fecha: DateISO;
    citas: CitaCard[];
    minutosDisponibles: number;
    minutosReservados: number;
  }[];
  docentesConEspacio: CapacidadDocente[];
}

interface MapaData {
  fecha: DateISO;
  hora: TimeHHmm;
  revisionPlano: string;
  espacios: EspacioEstado[];
}

interface CalendarioItem {
  id: Id;
  tipo: "CITA" | "EVENTO" | "PLAZO";
  titulo: string;
  inicio: string;
  fin: string | null;
  todoElDia: boolean;
  citaId: Id | null;
  estado: string;
  accionesPermitidas: string[];
}

interface CalendarioData {
  desde: DateISO;
  hasta: DateISO;
  items: CalendarioItem[];
  hoy: CalendarioItem[];
  proximosPlazos: CalendarioItem[];
}

interface SeguimientoData {
  columnas: {
    codigo: "PENDIENTE" | "CONFIRMADA" | "EN_ATENCION" | "COMPLETADA";
    titulo: string;
    total: number;
    items: CitaCard[];
    nextCursor: string | null;
  }[];
  casosAbiertos: number;
}

interface GestionData {
  gradosActivos: number;
  estudiantesActivos: number;
  apoderadosActivos: number;
  estudiantesConPrincipal: number;
  porcentajeConPrincipal: number | null;
}

interface EquipoData {
  directorio: Page<{
    idUsuario: Id;
    nombre: string;
    rol: string;
    area: string | null;
    idDocente: Id | null;
    capacidad: CapacidadDocente | null;
  }>;
}

interface ReportesData {
  desde: DateISO;
  hasta: DateISO;
  semanas: 6 | 12;
  kpis: Kpi[];
  areaActual: Punto[];
  areaComparativa: Punto[];
  barrasSemanales: {
    semanaInicio: DateISO;
    programadas: number;
    completadas: number;
    noAsistio: number;
    canceladas: number;
  }[];
}
```

## 4.4. Endpoints: Resumen

Controlador:

```text
ResumenRestController
```

| Método | Endpoint | Entrada | `data` |
|---|---|---|---|
| GET | `/api/resumen` | `fecha` | `ResumenData` |
| POST | `/api/resumen/siguiente-cita/posponer` | `citaId`, `minutos` | `{ "ocultaHasta": InstantISO }` |

La segunda operación es una preferencia de presentación por usuario. No cambia el horario de la cita.

## 4.5. Endpoints: Planificador

| Método | Endpoint | Entrada | `data` |
|---|---|---|---|
| GET | `/api/planificador` | `desde`, `area`, `docenteId` | `PlanificadorData` |
| GET | `/api/planificador/huecos` | `fecha`, `duracionMinutos`, filtros | `CapacidadDocente[]` |
| POST | `/api/planificador/simulaciones` | Comando de simulación | `PlanReprogramacion` |
| POST | `/api/planificador/reprogramaciones` | Plan confirmado | `CitaCard[]` |

Simulación:

```json
{
  "citaId": "145",
  "fechaDestino": "2026-11-25",
  "horaInicioDestino": "09:15",
  "modo": "CADENA_POSTERIOR",
  "version": 4
}
```

Plan:

```typescript
interface PlanReprogramacion {
  planId: string;
  expiraEn: InstantISO;
  requiereConfirmacion: boolean;
  movimientos: {
    citaId: Id;
    version: number;
    origen: {
      fecha: DateISO;
      horaInicio: TimeHHmm;
      horaFin: TimeHHmm;
    };
    destino: {
      fecha: DateISO;
      horaInicio: TimeHHmm;
      horaFin: TimeHHmm;
    };
  }[];
  advertencias: string[];
}
```

Aplicación:

```json
{
  "planId": "f6a3c522-3a6d-4c6f-a042-326da218d93b",
  "confirmado": true
}
```

El plan se conserva del lado servidor, ligado al actor. No aceptar un conjunto arbitrario de movimientos sin validación.

## 4.6. Endpoints: Mapa 2D

| Método | Endpoint | Entrada | `data` |
|---|---|---|---|
| GET | `/api/mapa-2d` | `fecha`, `hora` | `MapaData` |
| GET | `/api/mapa-2d/espacios/{id}` | `fecha` | `FichaEspacio` |
| GET | `/api/mapa-2d/docentes/{id}` | `fecha` | `FichaDocente` |
| POST | `/api/mapa-2d/asignaciones` | Espacio, docente e intervalo | `AsignacionEspacioDto` |
| PATCH | `/api/mapa-2d/asignaciones/{id}` | Cambios + versión | `AsignacionEspacioDto` |
| DELETE | `/api/mapa-2d/asignaciones/{id}` | `If-Match` | `204` |

```typescript
interface AsignacionEspacioDto {
  id: Id;
  espacio: Ref;
  docente: Ref;
  fecha: DateISO;
  horaInicio: TimeHHmm;
  horaFin: TimeHHmm;
  version: number;
}

interface FichaEspacio {
  espacio: EspacioEstado;
  asignaciones: AsignacionEspacioDto[];
  citas: CitaCard[];
}

interface FichaDocente {
  docente: Ref;
  fecha: DateISO;
  capacidad: CapacidadDocente;
  citas: CitaCard[];
  accionesPermitidas: string[];
}
```

Los cambios de cita desde el drawer utilizan `/api/citas`, no una segunda implementación de agenda dentro del controlador del mapa.

## 4.7. Endpoints: Calendario

| Método | Endpoint | Entrada | `data` |
|---|---|---|---|
| GET | `/api/calendario` | `desde`, `hasta`, filtros | `CalendarioData` |
| POST | `/api/calendario/eventos` | `EventoInput` | `EventoDto` |
| PATCH | `/api/calendario/eventos/{id}` | Campos + versión | `EventoDto` |
| DELETE | `/api/calendario/eventos/{id}` | `If-Match` | `204` |

```typescript
interface EventoInput {
  titulo: string;
  descripcion: string | null;
  inicio: InstantISO;
  fin: InstantISO;
  todoElDia: boolean;
  visibilidad: "INSTITUCIONAL" | "EQUIPO" | "PRIVADO";
}

interface EventoDto extends EventoInput {
  id: Id;
  version: number;
  accionesPermitidas: string[];
}
```

Crear una cita desde el calendario utiliza `POST /api/citas`.

## 4.8. Endpoints: Citas

| Método | Endpoint | Entrada | `data` |
|---|---|---|---|
| GET | `/api/citas` | Filtros y paginación | `Page<CitaCard>` |
| GET | `/api/citas/{id}` | ID | `CitaDetalle` |
| POST | `/api/citas` | `CrearCitaInput` | `CitaDetalle` |
| PATCH | `/api/citas/{id}` | Motivo/comentario permitidos | `CitaDetalle` |
| PATCH | `/api/citas/{id}/horario` | Fecha, inicio y fin | `CitaDetalle` |
| PATCH | `/api/citas/{id}/estado` | Estado y observación | `CitaDetalle` |
| POST | `/api/citas/{id}/solicitudes-cambio` | Horario solicitado y motivo | `SolicitudCambioDto` |
| DELETE | `/api/citas/{id}` | Motivo requerido + `If-Match` | `CitaDetalle` cancelada |
| POST | `/api/citas/{id}/asistencia` | Asistencia y observación | `AsistenciaDto` |
| PATCH | `/api/citas/{id}/asistencia` | Corrección justificada | `AsistenciaDto` |
| GET | `/api/citas/{id}/historial` | Paginación | `Page<HistorialItem>` |

Para interoperabilidad, el motivo de cancelación en `DELETE` se envía como query validada y limitada, o se adopta como operación principal:

```text
POST /api/citas/{id}/cancelaciones
```

No depender de un body en `DELETE`. Se recomienda la segunda variante para no colocar motivos potencialmente sensibles en URLs y logs; debe ser la utilizada por la UI.

```json
{
  "idEstudianteApoderado": "29",
  "idDocente": "18",
  "idEspacio": "12",
  "fecha": "2026-11-25",
  "horaInicio": "09:00",
  "horaFin": "09:30",
  "modalidad": "PRESENCIAL",
  "motivo": "Coordinación de acompañamiento académico",
  "comentarioAdicional": null
}
```

No aceptar:

```text
registradoPorIdUsuario
estado inicial arbitrario
fechaRegistro
version inicial
```

Esos valores los determina el servidor.

Cambio de horario:

```json
{
  "fecha": "2026-11-25",
  "horaInicio": "09:15",
  "horaFin": "09:45",
  "motivoCambio": "Ajuste coordinado de disponibilidad"
}
```

Precondición:

```http
If-Match: "cita-145-v4"
```

Tipos auxiliares:

```typescript
interface SolicitudCambioDto {
  id: Id;
  citaId: Id;
  fechaSolicitada: DateISO;
  horaInicioSolicitada: TimeHHmm;
  horaFinSolicitada: TimeHHmm;
  motivo: string;
  estado: "PENDIENTE" | "APROBADA" | "RECHAZADA";
  version: number;
}

interface AsistenciaDto {
  id: Id;
  citaId: Id;
  asistioApoderado: boolean;
  observacion: string | null;
  registradoPor: Ref;
  fechaRegistro: InstantISO;
  version: number;
}
```

`SolicitudCambioDto` requiere una entidad `SolicitudCambioCita` si se habilita el flujo de aprobación del apoderado. No debe almacenarse como texto suelto en el historial.

## 4.9. Endpoints: Seguimiento

| Método | Endpoint | Entrada | `data` |
|---|---|---|---|
| GET | `/api/seguimiento` | Filtros | `SeguimientoData` |
| GET | `/api/seguimiento/columnas/{estado}` | Cursor y filtros | Página por cursor de `CitaCard` |
| GET | `/api/seguimiento/casos` | Filtros | `Page<CasoDto>` |
| POST | `/api/seguimiento/casos` | Caso nuevo | `CasoDto` |
| GET | `/api/seguimiento/casos/{id}` | ID | `CasoDto` |
| PATCH | `/api/seguimiento/casos/{id}` | Cambios y versión | `CasoDto` |
| GET | `/api/seguimiento/casos/{id}/notas` | Paginación | `Page<NotaCasoDto>` |
| POST | `/api/seguimiento/casos/{id}/notas` | Nota y visibilidad | `NotaCasoDto` |
| POST | `/api/seguimiento/casos/{id}/cierre` | Motivo y versión | `CasoDto` |

```typescript
interface CasoDto {
  id: Id;
  estudiante: Ref;
  responsable: Ref;
  titulo: string;
  estado: "ABIERTO" | "EN_SEGUIMIENTO" | "CERRADO";
  fechaLimite: DateISO | null;
  citaIds: Id[];
  version: number;
  accionesPermitidas: string[];
}

interface NotaCasoDto {
  id: Id;
  casoId: Id;
  texto: string;
  visibilidad: "RESPONSABLES" | "DIRECCION";
  autor: Ref;
  fechaRegistro: InstantISO;
}
```

El arrastre Kanban utiliza:

```text
PATCH /api/citas/{id}/estado
```

No crear un estado paralelo que pueda quedar desincronizado.

## 4.10. Endpoints: Gestión Escolar

| Método | Endpoint | Resultado |
|---|---|---|
| GET | `/api/gestion` | `GestionData` |
| GET | `/api/gestion/grados-secciones` | `Page<GradoSeccionDto>` |
| POST | `/api/gestion/grados-secciones` | `GradoSeccionDto` |
| PATCH | `/api/gestion/grados-secciones/{id}` | `GradoSeccionDto` |
| DELETE | `/api/gestion/grados-secciones/{id}` | Desactivación, `204` |
| GET | `/api/gestion/estudiantes` | `Page<EstudianteDto>` |
| POST | `/api/gestion/estudiantes` | `EstudianteDto` |
| GET | `/api/gestion/estudiantes/{id}` | `EstudianteDto` |
| PATCH | `/api/gestion/estudiantes/{id}` | `EstudianteDto` |
| DELETE | `/api/gestion/estudiantes/{id}` | Desactivación, `204` |
| GET | `/api/gestion/apoderados` | `Page<ApoderadoDto>` |
| POST | `/api/gestion/apoderados` | `ApoderadoDto` |
| PATCH | `/api/gestion/apoderados/{id}` | `ApoderadoDto` |
| DELETE | `/api/gestion/apoderados/{id}` | Desactivación, `204` |
| POST | `/api/gestion/relaciones` | `RelacionDto` |
| PATCH | `/api/gestion/relaciones/{id}` | `RelacionDto` |
| DELETE | `/api/gestion/relaciones/{id}` | Desactivación, `204` |

```typescript
interface GradoSeccionDto {
  id: Id;
  nivel: "INICIAL" | "PRIMARIA" | "SECUNDARIA";
  grado: string;
  seccion: string;
  anioEscolar: number;
  activo: boolean;
  version: number;
}

interface EstudianteDto {
  id: Id;
  codigo: string;
  nombres: string;
  apellidoPaterno: string;
  apellidoMaterno: string | null;
  fechaNacimiento: DateISO | null;
  gradoSeccion: GradoSeccionDto;
  activo: boolean;
  version: number;
}

interface ApoderadoDto {
  id: Id;
  usuarioId: Id;
  nombres: string;
  apellidoPaterno: string;
  apellidoMaterno: string | null;
  correo: string;
  celular: string | null;
  activo: boolean;
  version: number;
}

interface RelacionDto {
  id: Id;
  estudianteId: Id;
  apoderadoId: Id;
  parentesco: string;
  esPrincipal: boolean;
  puedeReservar: boolean;
  recibeNotificaciones: boolean;
  activo: boolean;
  version: number;
}
```

Los inputs de creación excluyen IDs generados y versiones. Las relaciones recibidas se resuelven por ID; no se aceptan objetos JPA anidados desde el cliente.

## 4.11. Endpoints: Equipo

| Método | Endpoint | Resultado |
|---|---|---|
| GET | `/api/equipo` | `EquipoData` |
| GET | `/api/equipo/capacidad` | `CapacidadDocente[]` |
| GET | `/api/equipo/docentes/{id}` | `FichaDocente` |
| GET | `/api/equipo/docentes/{id}/disponibilidades` | `DisponibilidadDto[]` |
| POST | `/api/equipo/docentes/{id}/disponibilidades` | `DisponibilidadDto` |
| PATCH | `/api/equipo/disponibilidades/{id}` | `DisponibilidadDto` |
| DELETE | `/api/equipo/disponibilidades/{id}` | `204` |
| GET | `/api/equipo/docentes/{id}/bloqueos` | `BloqueoDto[]` |
| POST | `/api/equipo/docentes/{id}/bloqueos` | `BloqueoDto` |
| PATCH | `/api/equipo/bloqueos/{id}` | `BloqueoDto` |
| DELETE | `/api/equipo/bloqueos/{id}` | `204` |

```typescript
interface DisponibilidadDto {
  id: Id;
  docenteId: Id;
  diaSemana: number;
  horaInicio: TimeHHmm;
  horaFin: TimeHHmm;
  duracionCitaMinutos: number;
  fechaInicioVigencia: DateISO;
  fechaFinVigencia: DateISO;
  activo: boolean;
  version: number;
}

interface BloqueoDto {
  id: Id;
  docenteId: Id;
  fecha: DateISO;
  horaInicio: TimeHHmm;
  horaFin: TimeHHmm;
  motivo: string;
  activo: boolean;
  version: number;
}
```

Crear un bloqueo que afecta citas no las cancela silenciosamente. Debe rechazarse con conflictos o iniciar un procedimiento explícito de resolución.

La administración de cuentas y roles se separa en:

```text
/api/administracion/usuarios
/api/administracion/roles
```

Solo Administrador puede modificarlos. El directorio no es un mecanismo para elevar privilegios.

## 4.12. Endpoints: Reportes

| Método | Endpoint | Entrada | Resultado |
|---|---|---|---|
| GET | `/api/reportes` | `semanas=6|12`, `hasta`, filtros | `ReportesData` |
| GET | `/api/reportes/rendimiento` | Filtros y paginación | `Page<RendimientoDto>` |
| GET | `/api/reportes/exportacion.csv` | Los mismos filtros | Archivo CSV |

```typescript
interface RendimientoDto {
  docente: Ref;
  programadas: number;
  completadas: number;
  canceladas: number;
  noAsistio: number;
  tasaAsistencia: number | null;
  ocupacionPorcentual: number | null;
}
```

CSV:

```http
Content-Type: text/csv; charset=UTF-8
Content-Disposition: attachment; filename="aulacita-reporte-2026-11-24.csv"
Cache-Control: no-store
```

Columnas predeterminadas:

```csv
docente_id,docente,programadas,completadas,canceladas,no_asistio,tasa_asistencia,ocupacion_porcentual
```

## 4.13. Canal de actualización en vivo

Endpoint:

```text
GET /api/eventos
```

SSE:

```text
event: agenda.actualizada
id: 0193abc
data: {"resourceIds":["145"],"fecha":"2026-11-25","scopeRevision":"87"}
```

Reglas:

- Solo notifica recursos autorizados.
- No incluye motivos, nombres de estudiantes ni notas.
- El cliente invalida y vuelve a consultar.
- No se considera a SSE la fuente canónica del estado.
- Una conexión por pestaña.
- Heartbeat.
- Reconexión con espera incremental.
- Al reconectar sin historial suficiente, refresco completo.
- Publicación únicamente después del commit.

En despliegues con varias instancias se requiere un mecanismo compartido de distribución o una estrategia de recuperación basada en eventos persistidos. Un emisor local en memoria no alcanza para garantizar entrega entre nodos.

## 4.14. CSRF y Spring Security

Meta-tags:

```html
<meta name="_csrf" th:content="${_csrf.token}">
<meta name="_csrf_header" th:content="${_csrf.headerName}">
```

Este patrón está documentado para aplicaciones Servlet multipágina con JavaScript. [docs.spring](https://docs.spring.io/spring-security/reference/servlet/exploits/csrf.html)

Configuración conceptual:

```java
@Configuration
@EnableMethodSecurity
public class SecurityConfig {

    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http)
            throws Exception {

        http
            .authorizeHttpRequests(auth -> auth
                .requestMatchers(
                    "/login",
                    "/css/**",
                    "/js/**",
                    "/svg/**"
                ).permitAll()
                .requestMatchers("/api/administracion/**")
                    .hasRole("ADMINISTRADOR")
                .anyRequest().authenticated()
            )
            .formLogin(form -> form
                .loginPage("/login")
                .defaultSuccessUrl("/resumen", true)
                .permitAll()
            )
            .logout(logout -> logout
                .logoutSuccessUrl("/login?logout")
            );

        // CSRF permanece activo.
        // Agregar handlers JSON específicos para /api/**.
        // Configurar cookies, CSP y headers según despliegue.

        return http.build();
    }
}
```

No utilizar:

```java
csrf.disable()
```

No resolver fallos de CSRF permitiendo anónimamente operaciones de escritura.

## 4.15. Contrato JavaScript global

Se adopta una única fachada global:

```javascript
window.AulaCita
```

Y los nombres solicitados se publican una sola vez por compatibilidad:

```javascript
window.apiRequest
window.todayLima
window.setupBlocks
window.TalmoDrawer
window.TalmoMotion
```

No redefinirlos dentro de cada página.

### Orden de carga

```text
1. Inicialización mínima del tema.
2. GSAP 3, versión fijada, desde CDN.
3. core/bootstrap.js como módulo ES.
4. Importaciones del núcleo.
5. Inicialización de la vista actual.
```

El código no debe asumir que una variable global existe antes de finalizar el bootstrap.

### `apiRequest`

Firma:

```typescript
apiRequest<T>(
  path: string,
  options?: {
    method?: "GET" | "POST" | "PATCH" | "DELETE";
    query?: Record<string, string | number | boolean | null>;
    body?: unknown;
    headers?: Record<string, string>;
    signal?: AbortSignal;
    timeoutMs?: number;
    responseType?: "json" | "blob" | "text";
    idempotencyKey?: string;
  }
): Promise<T>
```

Comportamiento:

1. Solo acepta rutas internas autorizadas bajo `/api/`.
2. Usa `credentials:"same-origin"`.
3. Agrega CSRF a métodos de escritura.
4. Serializa JSON cuando corresponde.
5. No fija manualmente `Content-Type` para `FormData`.
6. Verifica `response.ok`.
7. Gestiona `204`.
8. No intenta parsear un CSV como JSON.
9. Detecta HTML inesperado.
10. Devuelve el sobre completo `{data,meta}` para JSON.
11. Lanza `ApiError`.
12. No reintenta escrituras automáticamente.
13. Distingue abortos de errores.
14. No muestra notificaciones globales que dupliquen las de la vista.

```typescript
interface ApiError extends Error {
  status: number;
  code: string;
  traceId: string | null;
  fieldErrors: {
    field: string;
    message: string;
  }[];
  conflicts: unknown[];
}
```

### `todayLima`

```javascript
function todayLima(now = new Date()) {
  const parts = new Intl.DateTimeFormat("en-US", {
    timeZone: "America/Lima",
    year: "numeric",
    month: "2-digit",
    day: "2-digit"
  }).formatToParts(now);

  const value = type =>
    parts.find(part => part.type === type)?.value;

  return `${value("year")}-${value("month")}-${value("day")}`;
}
```

No usar:

```javascript
new Date().toISOString().slice(0, 10)
```

como fecha de negocio, porque expresa la fecha UTC y puede no coincidir con Lima.

### `setupBlocks`

```typescript
setupBlocks(
  root: HTMLElement,
  options: {
    stepMinutes: 15;
    pixelsPerMinute: number;
    canMove: (citaId: string) => boolean;
    onPreview: (move: MovePreview) => void;
    onCommit: (move: MovePreview) => Promise<void>;
    onCancel: () => void;
  }
): {
  refresh(): void;
  destroy(): void;
}
```

Responsabilidades:

- Registrar pointer events y alternativa de teclado.
- Ajustar desplazamientos a 15 minutos.
- Soportar zoom y escala.
- Mantener una instantánea previa.
- No duplicar listeners.
- Bloquear un segundo commit simultáneo.
- Separar preview de persistencia.
- Revertir visualmente ante conflicto.
- Cancelar por Escape, pérdida de contexto o destrucción de vista.

La cuantización temporal se hace en minutos, no en píxeles almacenados.

### `TalmoDrawer`

```typescript
TalmoDrawer.open({
  type: "CITA" | "DOCENTE" | "ESPACIO" | "CASO",
  id: string,
  trigger: HTMLElement | null,
  fecha?: string
}): Promise<void>;

TalmoDrawer.close({
  reason: "BUTTON" | "ESCAPE" | "NAVIGATION"
}): Promise<void>;

TalmoDrawer.refresh(): Promise<void>;
TalmoDrawer.destroy(): void;
```

Requisitos:

- Una instancia activa.
- Cancelar la carga anterior al abrir otra ficha.
- Evitar que una respuesta vieja sobrescriba una ficha nueva.
- Focus trap.
- `aria-modal`.
- Bloqueo de scroll.
- Confirmación si existen cambios sin guardar.
- Drawer a pantalla completa en móvil.
- Restauración del foco al cerrar.

### `TalmoMotion`

```typescript
TalmoMotion.enter(root: HTMLElement): Promise<void>;
TalmoMotion.leave(root: HTMLElement): Promise<void>;
TalmoMotion.openDrawer(panel: HTMLElement): Promise<void>;
TalmoMotion.closeDrawer(panel: HTMLElement): Promise<void>;
TalmoMotion.feedback(element: HTMLElement, kind: string): void;
TalmoMotion.destroy(root: HTMLElement): void;
```

Reglas:

- Todas las funciones resuelven aunque GSAP no esté disponible.
- `prefers-reduced-motion` elimina desplazamientos no esenciales.
- Usar contextos para limpieza.
- No mantener referencias a vistas eliminadas.
- `enter()` debe ser idempotente por montaje.

GSAP documenta la reversión de animaciones mediante contextos y `matchMedia`; esa limpieza evita acumulación de animaciones y estilos al cambiar de vista. [gsap](https://gsap.com/blog/3-11/)

## 4.16. Idempotencia

Escrituras críticas:

```http
Idempotency-Key: 9ebc0a1e-298a-45e0-a5a0-6ca6e95a1030
```

Clave lógica:

```text
actor + método + ruta + idempotencyKey
```

Persistir:

```text
Hash del request
Estado de procesamiento
Código HTTP
Referencia/resultado de la operación
Fecha de expiración
```

Reglas:

- Mismo request y clave: devolver el mismo resultado.
- Misma clave y request diferente: `409 IDEMPOTENCY_KEY_REUSED`.
- Solicitudes simultáneas: exclusión mediante índice único y coordinación transaccional.
- No generar una clave nueva al reintentar exactamente el mismo envío por incertidumbre de red.
- Las respuestas almacenadas deben conservar el alcance del actor y no reutilizarse entre usuarios.

## 4.17. Criterios de aceptación de integración

La entrega de un módulo exige comprobar:

1. Ruta MVC funcionando.
2. Lectura real de API.
3. Acciones permitidas aplicadas.
4. Validación de servidor.
5. Estados de carga/vacío/error.
6. Dark Mode.
7. Teclado y reducción de movimiento.
8. Ausencia de errores de consola.
9. Limpieza al abandonar la vista.
10. Pruebas de acceso por rol.
11. Pruebas de concurrencia cuando escribe agenda.
12. Evidencia de persistencia.
13. No duplicación tras reintento.
14. Actualización de widgets relacionados.

Pruebas técnicas:

- JUnit y pruebas de dominio.
- MockMvc para seguridad, CSRF y contratos.
- Pruebas contra SQL Server real de integración, no solo H2.
- Prueba simultánea de dos reservas del mismo intervalo.
- Prueba de rollback completo de cascada.
- Playwright para drag, drawer, teclado y flujos.
- Capturas comparativas para validar la fidelidad visual cuando la referencia esté disponible.

***

# 5. Archivo `.windsurfrules`

El archivo siguiente está deliberadamente escrito como reglas operativas, no como una repetición completa de la SRS. Conviene guardar esta especificación en `docs/srs-aulacita.md` y mantener las reglas apuntando a ella.

La documentación recuperada reconoce `.windsurfrules` como formato heredado importable; su carga efectiva debe verificarse en la versión instalada del asistente. No se debe asumir que crear el archivo garantiza por sí solo que todas las reglas estén activas. [docs.windsurf](https://docs.windsurf.com/windsurf/cascade/memories)

```text
# AulaCita — Reglas de arquitectura y desarrollo

## Fuente de verdad
- Leer docs/srs-aulacita.md antes de modificar arquitectura o contratos.
- Si la SRS no está guardada, solicitar o documentar el contrato relevante.
- No inventar que una funcionalidad está implementada o probada.
- No modificar el stack ni introducir servicios externos sin aprobación.
- No sustituir la implementación por mocks o datos hardcodeados en producción.

## Stack obligatorio
- Java 17+.
- Spring Boot 3 con jakarta.*.
- Spring MVC, Thymeleaf, Spring Data JPA y Spring Security.
- Microsoft SQL Server; base de datos aulacitadb.
- JavaScript ES6+ modular.
- SVG para plano y gráficos.
- GSAP 3 desde CDN con versión fijada y degradación funcional.
- No introducir React, Vue, Next.js, Supabase, MySQL ni Firebase.

## Arquitectura
- Monolito modular organizado por dominio.
- Controladores MVC separados de RestControllers.
- Controladores -> servicios -> repositorios.
- Los controladores no acceden directamente a repositorios.
- No devolver entidades JPA como JSON.
- Usar DTOs de entrada, salida y proyecciones de lectura.
- No introducir dependencias circulares entre módulos.
- Centralizar las reglas de agenda en AgendaService y políticas de dominio.
- Usar migraciones versionadas; no ddl-auto=update en producción.
- No ejecutar migraciones destructivas sin autorización explícita.
- No borrar ni recrear bases existentes para resolver errores.

## Nueve módulos obligatorios
1. Resumen.
2. Planificador.
3. Mapa 2D.
4. Calendario.
5. Citas.
6. Seguimiento.
7. Gestión Escolar.
8. Equipo.
9. Reportes.
- No dejar módulos como enlaces vacíos.
- No duplicar lógica de citas dentro del mapa, calendario o Kanban.
- Todas las vistas deben tener loading, empty, error y success.

## Modelo de datos
- Conservar el núcleo:
  Usuario, Rol, Docente, Apoderado, Estudiante,
  EstudianteApoderado, DisponibilidadDocente, BloqueoDocente,
  Cita, EstadoCita, HistorialCita y AsistenciaCita.
- Incluir GradoSeccion para Gestión Escolar.
- Implementar Espacio y AsignacionEspacioDocente para el mapa.
- Implementar CasoSeguimiento y NotaCaso si hay expedientes.
- Implementar EventoCalendario para eventos no asociados a citas.
- Implementar SolicitudCambioCita si se permite aprobación de cambios.
- No simular entidades faltantes con texto arbitrario en Cita.
- Usar códigos estables de estado, no IDs numéricos hardcodeados.
- No borrar físicamente registros con historial de negocio.
- No usar cascadas de borrado que eliminen trazabilidad.

## Tiempo y agenda
- Zona de negocio: America/Lima.
- Fecha de agenda: LocalDate.
- Hora de agenda: LocalTime.
- Auditoría: Instant y datetimeoffset normalizado a UTC.
- Intervalos semiabiertos [inicio, fin).
- Pasos de agenda de 15 minutos.
- 08:00-19:00 es ventana visible inicial, no regla global inmutable.
- Validar disponibilidad, bloqueos, docente, estudiante, apoderado y espacio.
- Dirección es un área operativa, no un nivel educativo.
- Libre en el mapa no implica docente disponible.
- Sala Virtual no representa una ocupación física exclusiva por defecto.

## Estados
- PENDIENTE, CONFIRMADA, EN_ATENCION,
  COMPLETADA, CANCELADA y NO_ASISTIO.
- Validar transiciones en servidor.
- Reprogramar no inventa un estado adicional.
- No mover citas terminales.
- Kanban refleja EstadoCita; no crear un segundo estado desincronizado.
- No colocar CANCELADA o NO_ASISTIO en columnas incorrectas.
- Cierre de cita y asistencia deben ser coherentes y auditados.

## Transacciones y concurrencia
- Escrituras de agenda dentro de @Transactional.
- Usar bloqueo lógico SQL Server por recurso y fecha.
- sp_getapplock con propietario Transaction y resultado comprobado.
- Adquirir todos los bloqueos en orden determinista.
- Disponibilidades, bloqueos y asignaciones respetan el mismo protocolo.
- Revalidar conflictos dentro de la transacción.
- Usar @Version con BIGINT para edición optimista.
- No confundir rowversion binario con Long.
- Reprogramación en cadena: simulación, confirmación y commit atómico.
- Simular no reserva.
- Si falla una cita del lote, revertir todas.
- Publicar eventos únicamente después del commit.
- Implementar idempotencia persistida para comandos críticos.
- No reintentar escrituras automáticamente con una clave nueva.

## Seguridad
- Roles:
  ADMINISTRADOR, SECRETARIA, DIRECTOR, DOCENTE, APODERADO.
- Aplicar RBAC y autorización por recurso y campo.
- No confiar en IDs enviados por el cliente para determinar alcance.
- Ocultar botones no sustituye autorización.
- El administrador técnico no recibe acceso implícito a notas sensibles.
- CSRF siempre activo.
- Thymeleaf debe publicar:
  meta name="_csrf"
  meta name="_csrf_header"
- apiRequest agrega el header CSRF a escrituras.
- No usar csrf.disable().
- APIs devuelven 401/403 JSON, no HTML de login.
- Contraseñas con PasswordEncoder.
- No registrar contraseñas, tokens, motivos sensibles ni notas privadas.
- Secretos fuera del repositorio y del JavaScript.
- No publicar datos personales reales de menores en demos.
- Escapar texto; no insertar HTML o SVG no confiable.
- Revisar CSP para scripts, SVG y CDN.
- No otorgar permisos de servidor SQL para resolver errores de aplicación.

## Contratos REST
- Bases:
  /api/resumen
  /api/planificador
  /api/mapa-2d
  /api/calendario
  /api/citas
  /api/seguimiento
  /api/gestion
  /api/equipo
  /api/reportes
- JSON con camelCase.
- IDs como strings.
- Fechas YYYY-MM-DD; horas HH:mm.
- Éxito: {data, meta}.
- Error: application/problem+json con code y traceId.
- Lista paginada dentro de data:
  items, page, size, totalElements, totalPages.
- No cambiar contratos sin actualizar pruebas y documentación.
- Versiones individuales con ETag/If-Match.
- Lotes comprueban todas las versiones.
- No filtrar información de terceros en conflictos.
- Exportación CSV respeta filtros y permisos.
- Proteger CSV contra fórmulas de hoja de cálculo.
- No incluir notas confidenciales en exportaciones por defecto.
- Usar POST de cancelación con body para motivos sensibles.
- No depender de bodies DELETE ni poner motivos sensibles en URLs.

## Núcleo JavaScript
- Un único namespace window.AulaCita.
- Publicar una sola vez:
  apiRequest, todayLima, setupBlocks, TalmoDrawer, TalmoMotion.
- No redeclararlos en cada vista.
- Bootstrap termina antes de montar módulos.
- Cada módulo implementa mount(root, context) y cleanup.
- apiRequest valida status y content-type.
- Gestionar 204, JSON, texto y blob.
- No parsear CSV como JSON.
- No fijar Content-Type manual para FormData.
- Usar credentials same-origin.
- Soportar AbortController.
- No duplicar toasts ni listeners.
- todayLima usa Intl con America/Lima, no fecha UTC truncada.
- Cancelar respuestas antiguas al cambiar filtros o abrir otra ficha.

## Interfaz
- Adaptación Talmo guiada por referencia autorizada y SRS.
- No afirmar validación visual si no se inspeccionó la referencia.
- Bento Grid, radius de 20px, bordes sutiles de 1px.
- Barra superior flotante tipo cápsula.
- Iconos SVG lineales.
- Drawer derecho y modales limpios.
- Paleta:
  #0F172A, #1E293B, #2563EB, #10B981, #F3F2EE, #F8FAFC.
- Dark Mode persistente con manejo de fallo de localStorage.
- Tema inicial antes del primer pintado útil.
- Layout responsive.
- Drawer de pantalla completa en móvil.
- Escape, focus trap, restauración de foco y etiquetas accesibles.
- No depender únicamente del color.
- Alternativa de teclado a todas las operaciones de arrastre.

## Drag and drop
- Cuantizar en minutos, no persistir píxeles.
- Separar preview, simulación y persistencia.
- +15 min en Siguiente cita amplía duración.
- Más tarde oculta la tarjeta al usuario; no reprograma.
- <15m y 15m> desplazan inicio y fin.
- -15m y +15m cambian duración manteniendo inicio.
- Mostrar afectados antes de una cascada.
- No ejecutar cascadas silenciosas.
- Revertir preview si hay conflicto o cancelación.
- No permitir commits simultáneos del mismo control.

## GSAP
- Animaciones finitas y discretas.
- Prohibido repeat:-1 en widgets informativos.
- Respetar prefers-reduced-motion.
- Usar contextos/matchMedia y limpiar al salir.
- Animar preferentemente transform y opacity.
- La UI sigue funcionando si falla el CDN.
- Las promesas de movimiento deben resolver también sin GSAP.
- No bloquear navegación por una animación fallida.

## Tiempo real
- SSE en /api/eventos.
- Una conexión por pestaña.
- Eventos autorizados de invalidación, sin información sensible.
- Refrescar desde REST después del evento.
- Reconexión y recuperación con refresco completo cuando corresponda.
- No asumir que un emisor en memoria distribuye entre varios nodos.

## Reportes
- Métricas calculadas por backend sobre el alcance autorizado.
- Declarar numeradores y denominadores.
- Denominador cero => null y etiqueta Sin base de cálculo.
- Capacidad calculada con unión de intervalos para evitar doble conteo.
- Comparar periodos equivalentes.
- Tabla accesible equivalente a los gráficos.
- No inventar porcentajes ni llenar gráficos con datos falsos.

## Pruebas y entrega
- Probar dominio, seguridad, CSRF y contratos.
- Integración de agenda contra SQL Server.
- No sustituir pruebas SQL Server por H2 como única evidencia.
- Probar doble reserva simultánea.
- Probar rollback de reprogramación encadenada.
- Probar usuario sin permisos sobre un ID ajeno.
- Probar drawer, teclado, responsive y reduced motion.
- Probar reintentos sin duplicados.
- Verificar ausencia de ReferenceError y listeners duplicados.
- Antes de cerrar una tarea:
  compilar, ejecutar pruebas relevantes y revisar contratos.
- Si no se ejecutó una prueba, indicarlo explícitamente.
- No afirmar equivalencia píxel a píxel sin comparación visual.
```