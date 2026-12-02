import SwiftUI

struct LoginView: View {
    @EnvironmentObject var store: FarmNavStore
    @State private var username = ""
    @State private var password = ""
    @State private var error: String?
    @State private var busy = false

    var body: some View {
        VStack(spacing: 20) {
            Spacer()
            Text("🌾").font(.system(size: 72))
            Text("農地排程導航").font(.largeTitle.bold())
            Text("登入後即可與團隊同步").foregroundStyle(.secondary)

            VStack(spacing: 12) {
                TextField("帳號", text: $username)
                    .textInputAutocapitalization(.never)
                    .autocorrectionDisabled()
                    .textFieldStyle(.roundedBorder)
                SecureField("密碼", text: $password)
                    .textFieldStyle(.roundedBorder)
            }
            .padding(.top, 8)

            if let error {
                Text(error).foregroundStyle(.red).font(.footnote)
            }

            Button {
                busy = true; error = nil
                Task {
                    do { try await store.login(username: username, password: password) }
                    catch { self.error = error.localizedDescription }
                    busy = false
                }
            } label: {
                Group {
                    if busy { ProgressView().tint(.white) } else { Text("登入").bold() }
                }
                .frame(maxWidth: .infinity, minHeight: 48)
            }
            .buttonStyle(.borderedProminent)
            .tint(.orange)
            .disabled(busy || username.isEmpty || password.isEmpty)
            Spacer()
        }
        .padding(28)
    }
}
