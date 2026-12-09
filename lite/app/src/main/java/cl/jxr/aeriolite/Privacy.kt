package cl.jxr.aeriolite

// Generated from web/privacidad.html text (same wording everywhere).
const val PRIVACY_TEXT = """
Última actualización: 9 de diciembre de 2026


1. QUÉ ES TVOD Y QUIÉN RESPONDE
TVOD es una aplicación para ver canales, películas y series de un servicio de TV por internet (Xtream) que el usuario ya tiene o que el administrador de TVOD le asigna. TVOD no vende ni entrega contenido: solo reproduce el de ese servicio.
Responsable de los datos: el administrador de TVOD. Contacto: jordanriquelmeusa@gmail.com


2. QUÉ DATOS SE GUARDAN
Si usas TVOD sin iniciar sesión, todo queda solo en tu equipo y no se envía nada a TVOD.
Si inicias sesión con Google, se guarda:
• Tu correo y un identificador de cuenta que entrega Google. TVOD no recibe tu contraseña de Google ni otros datos de tu cuenta.
• Lo necesario para que tus equipos queden iguales: tu lista de canales, la opción elegida en cada canal, lo que has visto y dónde quedaste, tu lista "Ver más tarde" y un resumen de la guía de programación.
• Los datos de tu servicio de TV (servidor, usuario y clave), si los escribes, para no pedírtelos en tus otros equipos.
• Si vinculas un Roku: un código temporal y una clave del Roku asociada a tu cuenta.
• Si el administrador te asignó un servicio: tu correo junto a los datos de ese servicio.
TVOD no usa publicidad ni herramientas de análisis o rastreo, y no accede a tu ubicación, contactos, fotos ni micrófono.


3. PARA QUÉ SE USAN
Solo para que la aplicación funcione y para sincronizar tus equipos. Los datos no se venden, no se comparten con terceros y no se usan para publicidad.


4. DÓNDE SE GUARDAN Y QUIÉN PUEDE VERLOS
Los datos de las cuentas se guardan en Supabase, el servicio de base de datos que usa TVOD. Cada cuenta solo puede leer sus propios datos.
El panel de administración de la aplicación muestra solo las cuentas que prepara el administrador. No muestra los datos de servicio que escriben los usuarios.
Como responsable técnico, el administrador tiene acceso técnico a la base de datos. Se compromete a no consultar ni usar los datos de servicio que escriban los usuarios, salvo para resolver un problema que el propio usuario le pida.
Los datos de tu servicio de TV se guardan protegidos por el acceso de tu cuenta, pero sin cifrado adicional. Te recomendamos usar una clave que no uses en otros sitios.
Los canales se reproducen directamente entre tu equipo y el servidor de tu servicio de TV. La guía de programación se descarga de fuentes públicas.


5. CUÁNTO TIEMPO SE GUARDAN
Mientras mantengas tu cuenta en TVOD. Los códigos de Roku que no se confirman se borran a los 30 minutos.


6. CÓMO BORRAR TUS DATOS
En la aplicación: Configuración → Cuenta de Google → "Borrar mis datos de la nube". Se eliminan tu lista de canales, tu historial, los datos de tu servicio, los Roku vinculados y tu cuenta en TVOD.
Lo guardado en tu equipo se borra al desinstalar la aplicación.
Si el administrador te asignó un servicio, puedes pedirle que borre ese registro. También puedes escribir al contacto para pedir acceso, corrección o eliminación de tus datos, conforme a la legislación chilena de protección de datos personales.


7. MENORES DE EDAD
TVOD no está dirigida a menores de edad.


8. CAMBIOS
Si esta política cambia, la nueva versión se publica en la aplicación y en tvod.vercel.app/privacidad con su fecha de actualización.
"""
