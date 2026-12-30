<p align="center">
  <a href="README.md">简体中文</a> · <a href="README.zh-Hant.md">繁體中文</a> · <a href="README.en.md">English</a> · <a href="README.ja.md">日本語</a> · <a href="README.ko.md">한국어</a> · <b>Español</b> · <a href="README.fr.md">Français</a>
</p>

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="assets/readme/es/dark.webp">
  <img src="assets/readme/es/hero.webp" width="100%" alt="DSHarness Go en iPhone, mostrando la pantalla de chat en español y la galería de plugins">
</picture>

<h1 align="center">DSHarness Go</h1>

<p align="center">
  Lleva DeepSeek Harness en tu iPhone. Conversa tus ideas por voz, deduce ecuaciones en LaTeX o continúa un proyecto lejos de tu escritorio.
</p>

<a id="download"></a>
<p align="center">
  <b><a href="https://apps.apple.com/app/id6852107321">App Store ↗</a>　 ·　 <a href="https://testflight.apple.com/join/v1gJrgH4">Unirse a TestFlight ↗</a></b>
</p>
<p align="center">
  <sub>iOS 18+ · Liquid Glass nativo en iOS 26　｜　<a href="https://github.com/mionio233-collab/dsharness-go/releases">Versiones e IPA</a>　｜　<a href="https://dsharnessgo.top/">Sitio web</a>　｜　<a href="CHANGELOG.md">Historial de cambios</a></sub>
</p>

<p align="center">
  <a href="#live">Voz en vivo</a>　·　<a href="#math">LaTeX</a>　·　<a href="#reasoning">Razonamiento</a>　·　<a href="#desktop">Ordenador</a>　·　<a href="#tasks">Panel de trabajo</a>　·　<a href="#glass">Temas y plugins</a>
</p>

> **¿Primera vez aquí?** Configura DeepSeek, OpenAI, Anthropic o un proveedor compatible para empezar a chatear. Para continuar sesiones de tu ordenador, consulta [conexión con ordenador](#desktop).

<a id="live"></a>

## Voz en vivo

<p align="center">
  <img src="assets/readme/es/voice.webp" width="100%" alt="Ajustes de Voz en vivo y timbres, paquetes neuronales locales y galería de voces en iPhone">
</p>

Toca la onda sonora en **Chat**. Pregunta «¿Es buen día el sábado para hacer senderismo?». Mientras reproduce la respuesta, interrumpe diciendo «Mejor el domingo por la mañana, cerca del metro». La app deja de hablar al instante para escuchar tu nueva petición. Para dictado, mantén pulsado el micrófono y desliza hacia arriba para cancelar.

- **Interrupción natural.** El audio dúplex reproduce frase a frase. Usa **Estándar** con altavoz, **Sensible** con auriculares o **Solo toque** para control manual.
- **Alterna entre voz y texto.** Silencia el micrófono, escribe una consulta o añade imágenes desde Fotos o la cámara. Activa o desactiva la sincronización de texto con audio, tonos interactivos y **Leer respuestas automáticamente**. Cambia de modelo o timbre en mitad de la sesión; el **Chat temporal** no guarda historial al salir.
- **Elige tu voz.** Escucha vistas previas, ajusta velocidad y tono conversacional, graba y transcribe una muestra o diseña un timbre mediante descripción. Clona solo tu propia voz o muestras con autorización.
- **Modelo dedicado para voz.** Prioriza automáticamente modelos Flash rápidos entre tus proveedores configurados, fija un modelo concreto o sigue el chat actual sin alterar los ajustes de razonamiento del chat principal.

### Tiempo, lugares y direcciones en directo

<p align="center">
  <a href="assets/readme/es/live-weather.webp"><img src="assets/readme/es/live-weather.webp" width="31%" alt="Tarjeta meteorológica con temperatura actual, probabilidad de lluvia y previsión por horas"></a>
  <a href="assets/readme/es/live-places.webp"><img src="assets/readme/es/live-places.webp" width="31%" alt="Recomendaciones de cafeterías en Shanghái con mapas interactivos"></a>
  <a href="assets/readme/es/live-address.webp"><img src="assets/readme/es/live-address.webp" width="31%" alt="Dirección postal, apps de mapas disponibles y botón Copiar dirección en iPhone"></a>
</p>

**Consulta el pronóstico.** Pregunta por el tiempo para ver las condiciones actuales, máximas, mínimas y probabilidad de precipitación, cambiando entre **Temp.**, **Lluvia** y **Viento** hora a hora.

**Encuentra una dirección.** Pregunta «¿Cafeterías en Shanghai?» y toca cualquier tarjeta para ver su dirección, copiarla o abrir la navegación en Amap, Baidu, Tencent, Google Maps o Apple Maps.

<sub>Toca cualquier captura para ampliarla. Tomadas en un iPhone real con v1.3.2 usando Apple WeatherKit y MapKit. Al compilar desde el código fuente se requiere el entitlement de WeatherKit para las tarjetas meteorológicas.</sub>

### Descarga solo los paquetes de voz que necesites

| Motor local | Qué hace en iPhone | Tamaño |
| --- | --- | ---: |
| **SenseVoice Small** | Reconoce mandarín, cantonés, inglés, japonés y coreano para conversación y dictado | ~228 MB |
| **Kokoro** | 103 voces en chino e inglés para respuestas en directo, vistas previas y lectura | ~177 MB |
| **ZipVoice** | Clona voces en chino o inglés en el dispositivo desde audio de referencia sin entrenamiento | ~187 MB |
| **OmniVoice Q4 / Q8** | Síntesis multilingüe acelerada con Metal, clonación y diseño de voz por texto (pesos solo para uso no comercial) | 659 MB / 1.39 GB |

En **Ajustes → Voz en vivo y timbres**, elige Hugging Face o un espejo, reanuda descargas o elimina paquetes. **El reconocimiento y la síntesis sin conexión no requieren clave API de voz.** El acceso a internet para responder depende del modelo elegido; los servicios en la nube, el tiempo y los lugares sí requieren conexión.

<details>
<summary><b>Capturas de ajustes de voz en iPhone, latencia y control de eco</b></summary>

<p align="center">
  <img src="assets/readme/es/voices.webp" width="31%" alt="Paquetes neuronales locales de voz en iPhone">
  <img src="assets/readme/es/tones1.webp" width="31%" alt="Galería de voces y tono conversacional en iPhone">
  <img src="assets/readme/es/tones2.webp" width="31%" alt="Velocidad, texto sincronizado, tonos y sensibilidad de interrupción en iPhone">
</p>

- **Detección de pausa** reducida de 0,88 s a 0,52 s, o hasta 0,34 s tras puntuación final. OmniVoice precalienta Metal para acortar el arranque (el tiempo de respuesta del modelo varía aparte).
- **Modo altavoz** combina cancelación de eco por hardware, atenuación breve y verificación de transcripción para evitar autointerrupciones.
- **Otros motores** incluyen SiliconFlow CosyVoice2 / IndexTTS2, Fish Audio, Fish Speech propio, MiniMax y servicios compatibles con OpenAI, con clave dedicada, reutilización de proveedor y respaldo de voz del sistema. Verifica tus permisos antes de subir muestras a la nube.
- **¿Compilas desde el código fuente?** Sigue la [guía de frameworks de voz nativos](iosApp/README.md). Las compilaciones sin estos frameworks usan la voz del sistema.

</details>

<a id="math"></a>

## Símbolos matemáticos y LaTeX

<p align="center">
  <img src="assets/readme/es/math.webp" width="100%" alt="Vista previa en vivo de la integral gaussiana y confirmación como fórmula adjunta en iPhone">
</p>

1. **Escribe o pega.** Toca `ƒx` para insertar fracciones, raíces, superíndices, subíndices, integrales, sumatorios, límites y funciones por tramos. Inserta `±`, `α`, `π`, `≤`, `≥` y `→` al toque o pega LaTeX completo.
2. **Confirma.** Revisa la vista previa y toca **Confirmar fórmula**. La ecuación se adjunta como chip y deja libre el campo para preguntar «¿Por qué esta integral equivale a la mitad de la raíz de π?». El modelo recibe el LaTeX íntegro.
3. **Lee.** Las fórmulas en línea fluyen con el texto y las ecuaciones largas se desplazan horizontalmente. La composición tipográfica nativa sin conexión abarca el compositor, mensajes, respuestas y tablas, incluyendo matrices, vectores y fracciones multilínea.

**Prueba pegando esto**

```latex
$$\int_0^\infty e^{-x^2}\,dx = \frac{\sqrt{\pi}}{2}$$
```

El analizador actualizado reconoce LaTeX multilínea sin delimitadores y evita confundir rutas con fórmulas. Las tablas Markdown ajustan texto largo, se desplazan en un área acotada, fijan encabezado y primera columna y se copian como CSV o Markdown.

<a id="reasoning"></a>

## Cinco niveles de razonamiento y deslizador estelar

<p align="center">
  <a href="assets/readme/es/reason.webp"><img src="assets/readme/es/reason.webp" width="100%" alt="Panel de Nivel de pensamiento en nivel Alto con Modo relámpago activo en iPhone"></a>
</p>

Toca el nombre del modelo y abre **Nivel de pensamiento**. Desliza entre **Desact., Bajo, Medio, Alto y Ultra**: baja el nivel para redacciones rápidas o muévelo a la derecha para demostraciones paso a paso.

Al elegir **Ultra** o activar el **rayo** (**Modo relámpago**), la barra cambia a un degradado azul-violeta con estelas luminosas. La flecha de reinicio vuelve a **Medio** y desactiva el impulso. Los parámetros admitidos dependen del modelo.

<details>
<summary><b>Compara el menú de modelos, la barra estándar y el efecto estelar en iPhone</b></summary>

<p align="center">
  <a href="assets/readme/es/models.webp"><img src="assets/readme/es/models.webp" width="31%" alt="Acceso a Nivel de pensamiento en el menú de modelos"></a>
  <a href="assets/readme/es/standard.webp"><img src="assets/readme/es/standard.webp" width="31%" alt="Nivel Alto sin Modo relámpago"></a>
  <a href="assets/readme/es/stars.webp"><img src="assets/readme/es/stars.webp" width="31%" alt="Nivel Alto con Modo relámpago activo"></a>
</p>

</details>

<a id="desktop"></a>

## Conexión con ordenador

<p align="center">
  <a href="assets/readme/es/desktop.webp"><img src="assets/readme/es/desktop.webp" width="100%" alt="Panel de escaneo QR LAN y clave de emparejamiento en iPhone junto al diagrama de conexión"></a>
</p>

Aléjate del escritorio mientras una tarea sigue en marcha. Desde el iPhone puedes ver el avance, añadir indicaciones, responder preguntas de herramientas, aprobar acciones y recibir archivos.

1. Instala [DSH Go-workspace](https://github.com/Xiamen-Menggenda-Technology-Co-Ltd/DSH-Go-workspace-site/releases/tag/plugin-v0.6.4-desktop.16) en tu ordenador con el comando de abajo.
2. Abre **Conectar ordenador** en el panel lateral del iPhone y selecciona tu equipo en línea mediante el relé con la misma cuenta.
3. En la misma red local, despliega **Otro: escanear QR LAN o pegar clave** para escanear el código QR del ordenador o pegar el enlace/clave de emparejamiento.

```sh
dsh plugin --profile web add https://github.com/Xiamen-Menggenda-Technology-Co-Ltd/DSH-Go-workspace-site/releases/download/plugin-v0.6.4-desktop.16/dsh-go-workspace-0.6.4-desktop.16.tgz
```

El plugin de escritorio `0.6.4-desktop.16` es compatible con DSH 0.3 y React 19, con soporte de `questions` interactivas y panel de control Liquid Glass.

<a id="tasks"></a>

## Panel de trabajo y automatizaciones

<p align="center">
  <a href="assets/readme/es/workspace.webp"><img src="assets/readme/es/workspace.webp" width="100%" alt="Programación diaria y permisos de herramientas en Nueva automatización junto al Panel de trabajo de iPhone"></a>
</p>

**Resumen diario automático**　Abre **Programado** en el menú lateral y crea una **Nueva automatización** con «Resume el progreso de ayer y enumera tres tareas pendientes para hoy». Elige modelo, espacio de archivo y horario, y controla por separado escritura de archivos, acceso web y generación de imágenes.

**Horarios en iOS**　El sistema planifica las ejecuciones en segundo plano. Si necesitas una hora exacta, añade la acción de automatización de DSHarness en **Atajos → Automatización personal**.

**Abrir banco de trabajo**　Toca `+` junto al campo de texto y elige **Abrir banco de trabajo**. Gestiona acciones en **Rápido**, cambia pestañas del entorno aislado en **Terminal** y revisa llamadas de herramientas en **Cronología**. También puedes encolar el siguiente mensaje mientras llega una respuesta.

<p align="center">
  <a href="assets/readme/es/ios-actions.webp"><img src="assets/readme/es/ios-actions.webp" width="23%" alt="Menú de herramientas y adjuntos"></a>
  <a href="assets/readme/es/bench.webp"><img src="assets/readme/es/bench.webp" width="23%" alt="Acciones rápidas del panel de trabajo"></a>
  <a href="assets/readme/es/terminal.webp"><img src="assets/readme/es/terminal.webp" width="23%" alt="Terminal sandbox en iPhone"></a>
  <a href="assets/readme/es/schedule.webp"><img src="assets/readme/es/schedule.webp" width="23%" alt="Editor de nueva automatización"></a>
</p>

<details>
<summary><b>Chat temporal e historial</b></summary>

Usa **Chat temporal** para probar un prompt sin guardar el hilo al salir. Reproduce conversaciones existentes desde el panel de trabajo o importa un archivo `conversations.json` exportado de DeepSeek.

<p align="center">
  <a href="assets/readme/es/temporary.webp"><img src="assets/readme/es/temporary.webp" width="31%" alt="Chat temporal en iPhone"></a>
</p>

</details>

### Modelos locales, multimodal y capacidades del teléfono

<p align="center">
  <a href="assets/readme/es/local.webp"><img src="assets/readme/es/local.webp" width="31%" alt="Importación de GGUF, fuentes de descarga y almacenamiento en Modelos locales"></a>
  <a href="assets/readme/es/media.webp"><img src="assets/readme/es/media.webp" width="31%" alt="Ajustes multimodales de imagen, música y vídeo"></a>
  <a href="assets/readme/es/skills.webp"><img src="assets/readme/es/skills.webp" width="31%" alt="Atajos de Siri, permisos del sistema y habilidades locales IA"></a>
</p>

Importa archivos GGUF o gestiona descargas en **Modelos locales** revisando antes el aviso de memoria del dispositivo. Configura proveedores independientes para imágenes, música y vídeo en **Multimodal**. Administra Atajos de Siri, permisos del sistema y archivos `SKILL.md` en **Capacidades del teléfono y habilidades IA**, o limita un espacio a solo lectura.

<a id="glass"></a>

## Liquid Glass, plugins y tarjetas compartidas

<p align="center">
  <a href="assets/readme/es/looks.webp"><img src="assets/readme/es/looks.webp" width="100%" alt="Tarjeta de captura Liquid Glass, opciones de Tema y Liquid Glass y Galería de plugins"></a>
</p>

Personaliza color, intensidad de desenfoque e icono de la app en **Tema y Liquid Glass**, o instala materiales de cristal, animaciones de pensamiento y mascotas en la [Galería de plugins](https://github.com/mionio233-collab/dsh-go-plugins). En el panel de trabajo toca **Crear tarjeta**, elige cuántos turnos incluir y decide si mostrar preguntas y estadísticas antes de guardar o compartir.

<details>
<summary><b>Ver temas, iconos, plugins y tarjeta compartida en iPhone</b></summary>

<p align="center">
  <a href="assets/readme/es/theme.webp"><img src="assets/readme/es/theme.webp" width="23%" alt="Apariencia, colores de acento e iconos oficiales"></a>
  <a href="assets/readme/es/appearance.webp"><img src="assets/readme/es/appearance.webp" width="23%" alt="Plugins de tema, desenfoque y Slim Mode"></a>
  <a href="assets/readme/es/plugins.webp"><img src="assets/readme/es/plugins.webp" width="23%" alt="Galería de plugins"></a>
  <a href="assets/readme/es/share.webp"><img src="assets/readme/es/share.webp" width="23%" alt="Vista previa de Compartir tarjeta de captura"></a>
</p>

</details>

## Más novedades · 25–30 de diciembre

| Área | Cambios destacados |
| --- | --- |
| Panel nativo iOS | SwiftUI con Liquid Glass de iOS 26, cuatro modos de tarea y niveles de aprobación, hasta 16 rondas de herramientas, terminal sandbox, Calendario, Recordatorios, mapas, compartir y Atajos. Correcciones para resultados de herramientas y presupuesto de razonamiento de Anthropic. |
| Conversaciones | Borradores, adjuntos, fórmulas, modos y espacios independientes por hilo. Las tareas en segundo plano no bloquean el compositor. Guardado incremental por sesión para proteger el historial. |
| Documentos y medios | Crea y abre archivos Word, PowerPoint y Excel. Compatibilidad Office y errores de Fotos mejorados. Genera imágenes, música y vídeo; abre HTML, SVG, PDF, ZIP, código y medios dentro de la app, con reproducción de chats y tarjetas de cristal. |
| Apariencia | Cinco temas, tres niveles de desenfoque, cuatro iconos, onda de puntos al cambiar entre Chat y Tareas, cabecera difuminada y fondo aurora oscuro. Desplazamiento fluido a 120 Hz en la galería de plugins, caché de imágenes y mejoras de streaming. |
| Cuentas e idiomas | Siete idiomas de interfaz integrados (简体中文, 繁體中文, English, 日本語, 한국어, Español y Français), avisos de ubicación más claros, validación previa de usuario, verificación reutilizable al reintentar y eliminación de cuenta en la app. |
| Automatización y archivos | Tareas programadas, permisos de solo lectura estrictos, separación de adjuntos con el mismo nombre y validación previa al importar archivos o reemplazar modelos. |

Las versiones de App Store y TestFlight se actualizan desde sus respectivos canales; las compilaciones de GitHub conservan la comprobación de actualizaciones integrada.

## Instalación y código fuente

- **Instalar** desde [App Store](https://apps.apple.com/app/id6852107321) (compra única disponible fuera de China continental al precio local) o [unirse a TestFlight](https://testflight.apple.com/join/v1gJrgH4).
- **Compilar** desde el [código fuente de iOS v1.3.2](iosApp) siguiendo la [guía de Xcode](iosApp/README.md). Los IPA sin firmar en [GitHub Releases](https://github.com/mionio233-collab/dsharness-go/releases) requieren firma propia.

<sub>Todas las capturas de esta página se tomaron en un iPhone real con la interfaz en español; algunas muestran regiones concretas y tienen los dominios privados ocultos. Las funciones pueden variar según la versión y el canal de distribución.</sub>

[Historial de cambios](CHANGELOG.md) · [Comentarios](https://github.com/mionio233-collab/dsharness-go/issues) · [Privacidad](https://dsharnessgo.top/privacy.html) · [Términos](https://dsharnessgo.top/terms.html) · [AGPL-3.0](LICENSE) · [Licencias de terceros](THIRD_PARTY_LICENSES)

DSHarness Go es un cliente móvil independiente de terceros sin afiliación, representación, asociación ni respaldo de DeepSeek. DeepSeek conserva sus nombres, marcas, logotipos y derechos de autor. Los componentes de terceros y recursos comunitarios se rigen por sus respectivas licencias.
