import SwiftUI

struct SettingsView: View {
    @EnvironmentObject var m: AppModel
    @ObservedObject var cloud = Cloud.shared
    @Environment(\.dismiss) private var dismiss
    @State private var signError: String?

    var body: some View {
        NavigationStack {
            Form {
                Section("Cuenta de Google") {
                    if cloud.signedIn {
                        Text(cloud.email ?? "Sesión iniciada").font(.headline)
                        if cloud.busy { Text("Sincronizando…").foregroundColor(.secondary) }
                        else if let e = cloud.lastError { Text("Error al sincronizar: \(e)").foregroundColor(.orange) }
                        else if let t = cloud.lastOK { Text("Sincronizado a las \(hhmm(t))").foregroundColor(.secondary) }
                        Button("Sincronizar ahora") { cloud.syncNow { _ in } }
                        Button("Cerrar sesión", role: .destructive) { cloud.signOut() }
                    } else {
                        Text("Seguir viendo, Ver más tarde y las opciones de canales iguales en la TV, el teléfono, el Mac y este iPad.")
                            .foregroundColor(.secondary)
                        Button("Iniciar sesión con Google") {
                            cloud.signIn { err in
                                signError = err
                                if err == nil {
                                    m.history = Store.load("history", [Watch].self) ?? []
                                    m.later = Store.load("later", [VodItem].self) ?? []
                                }
                            }
                        }
                        if let e = signError { Text(e).foregroundColor(.orange) }
                    }
                }
                Section("Idioma") {
                    Picker("Audio de películas y series", selection: $m.audioLang) {
                        Text("Español").tag("es"); Text("Inglés").tag("en"); Text("Original").tag("orig")
                    }
                    Picker("Subtítulos", selection: $m.subLang) {
                        Text("No").tag("off"); Text("Español").tag("es"); Text("Inglés").tag("en")
                    }
                }
                Section("Pantalla") {
                    Toggle("Datos técnicos (resolución, velocidad, buffer)", isOn: $m.showStats)
                }
                Section("Ocultar") {
                    NavigationLink("Canales") { ChannelFilter() }
                    NavigationLink("Categorías de películas") { CategoryFilter(series: false) }
                    NavigationLink("Categorías de series") { CategoryFilter(series: true) }
                }
                Section("Servicio") {
                    Button("Lista de canales…") { dismiss(); DispatchQueue.main.asyncAfter(deadline: .now() + 0.4) { m.openSetup(nil) } }
                    Button("Cuenta de películas y series…") {
                        dismiss()
                        DispatchQueue.main.asyncAfter(deadline: .now() + 0.4) { m.accountMessage = ""; m.showAccount = true }
                    }
                    Button("Actualizar guía") { m.refreshGuide(force: true); m.say("Actualizando la guía…") }
                }
                Section {
                    Text("Gestos: desliza arriba/abajo sobre el canal para cambiar, a la derecha para la lista de canales y a la izquierda para la guía. Toca para ver la información.")
                        .font(.footnote).foregroundColor(.secondary)
                    Text("TVOD para iPad " + (Bundle.main.infoDictionary?["CFBundleShortVersionString"] as? String ?? ""))
                        .font(.footnote).foregroundColor(.secondary)
                }
            }
            .navigationTitle("Configuración")
            .toolbar { ToolbarItem(placement: .confirmationAction) { Button("Listo") { dismiss() } } }
        }
        .preferredColorScheme(.dark)
    }
}

struct ChannelFilter: View {
    @EnvironmentObject var m: AppModel

    var body: some View {
        List(m.channels, id: \.number) { ch in
            Toggle("\(ch.number)  \(ch.name)", isOn: Binding(
                get: { !m.hiddenChannels.contains(ch.name) },
                set: { _ in m.toggleHidden(channel: ch.name) }))
        }
        .navigationTitle("Canales visibles")
    }
}

struct CategoryFilter: View {
    @EnvironmentObject var m: AppModel
    let series: Bool

    var body: some View {
        let cats = m.categories[series] ?? []
        let hidden = series ? m.hiddenSeriesCats : m.hiddenMovieCats
        Group {
            if cats.isEmpty {
                Text("Abre \(series ? "Series" : "Películas") una vez para cargar sus categorías.").foregroundColor(.secondary).padding()
            } else {
                List(cats) { c in
                    Toggle(c.name, isOn: Binding(
                        get: { !hidden.contains(c.id) },
                        set: { _ in m.toggleHidden(category: c.id, series: series) }))
                }
            }
        }
        .navigationTitle(series ? "Categorías de series" : "Categorías de películas")
    }
}

struct SetupView: View {
    @EnvironmentObject var m: AppModel

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    Text(m.setupMessage).foregroundColor(.secondary)
                    TextField("https://…", text: $m.listURL)
                        .keyboardType(.URL).textInputAutocapitalization(.never).autocorrectionDisabled()
                }
                Button("Guardar") { m.saveSetup() }.bold()
            }
            .navigationTitle("Lista de canales")
            .toolbar {
                if !m.channels.isEmpty {
                    ToolbarItem(placement: .cancellationAction) { Button("Cancelar") { m.showSetup = false; m.play(m.current) } }
                }
            }
        }
        .preferredColorScheme(.dark)
    }
}

struct AccountView: View {
    @EnvironmentObject var m: AppModel
    @State private var server = ""
    @State private var user = ""
    @State private var pass = ""

    var body: some View {
        NavigationStack {
            Form {
                if !m.accountMessage.isEmpty { Text(m.accountMessage).foregroundColor(.secondary) }
                TextField("Servidor (https://…)", text: $server).keyboardType(.URL).textInputAutocapitalization(.never).autocorrectionDisabled()
                TextField("Usuario", text: $user).textInputAutocapitalization(.never).autocorrectionDisabled()
                SecureField("Clave", text: $pass)
                Button("Guardar") {
                    if m.saveAccount(XtreamAccount(base: server.trimmingCharacters(in: .whitespaces), user: user.trimmingCharacters(in: .whitespaces),
                                                   pass: pass.trimmingCharacters(in: .whitespaces))) {
                        m.go(m.vodSection)
                    }
                }.bold()
            }
            .navigationTitle("Cuenta del servicio")
            .toolbar { ToolbarItem(placement: .cancellationAction) { Button("Cancelar") { m.showAccount = false } } }
            .onAppear {
                let a = m.xtream()
                server = a?.base ?? "https://"
                user = a?.user ?? ""
                pass = a?.pass ?? ""
            }
        }
        .preferredColorScheme(.dark)
    }
}
