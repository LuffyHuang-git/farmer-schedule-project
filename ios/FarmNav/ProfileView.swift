import SwiftUI

struct ProfileView: View {
    @EnvironmentObject var store: FarmNavStore

    var body: some View {
        NavigationStack {
            List {
                if let s = store.session {
                    Section("帳號") {
                        LabeledContent("名稱", value: s.displayName)
                        LabeledContent("角色", value: s.role.label)
                        LabeledContent("車輛", value: s.vehicleRole.label)
                    }
                }
                Section {
                    Button("登出", role: .destructive) { store.logout() }
                }
                Section {
                    Text("版本 1.1.0（iOS）").font(.footnote).foregroundStyle(.secondary)
                }
            }
            .navigationTitle("我的")
        }
    }
}
