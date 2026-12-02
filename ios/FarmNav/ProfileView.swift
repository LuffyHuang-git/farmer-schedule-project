import SwiftUI
import MapKit

struct ProfileView: View {
    @EnvironmentObject var store: FarmNavStore
    @EnvironmentObject var location: LocationService
    @State private var vehicleName = ""
    @State private var role = VehicleRole.HARVESTER
    @State private var sharing = true
    @State private var loaded = false
    @AppStorage("voiceEnabled") private var voiceEnabled = true

    var body: some View {
        NavigationStack {
            List {
                if let s = store.session {
                    Section("帳號") {
                        LabeledContent("名稱", value: s.displayName)
                        LabeledContent("角色", value: s.role.label)
                    }
                }
                Section("我的車輛") {
                    TextField("顯示名稱", text: $vehicleName)
                    Picker("車種", selection: $role) {
                        ForEach(VehicleRole.allCases, id: \.self) { Text($0.label).tag($0) }
                    }
                    Toggle("分享我的位置給隊友", isOn: $sharing)
                    Toggle("語音播報", isOn: $voiceEnabled)
                    Button("儲存車輛設定") {
                        Task {
                            await store.upsertSelfVehicle(name: vehicleName, role: role, sharing: sharing)
                            if sharing && role != .NONE { location.start() } else { location.stop() }
                        }
                    }
                }
                Section("隊友位置") {
                    TeamMapView().frame(height: 260).listRowInsets(EdgeInsets())
                    ForEach(store.vehicles) { v in
                        HStack {
                            Text(v.role.label).font(.caption.bold()).padding(6).background(.orange.opacity(0.2), in: Circle())
                            VStack(alignment: .leading) {
                                Text(v.displayName)
                                Text(v.isOnline ? "線上" : "離線").font(.caption).foregroundStyle(v.isOnline ? .green : .secondary)
                            }
                        }
                    }
                }
                Section { Button("登出", role: .destructive) { store.logout() } }
                Section { Text("版本 1.1.0（iOS）").font(.footnote).foregroundStyle(.secondary) }
            }
            .navigationTitle("我的")
            .onAppear {
                guard !loaded, let s = store.session else { return }
                loaded = true
                vehicleName = s.displayName; role = s.vehicleRole == .NONE ? .HARVESTER : s.vehicleRole
                if let me = store.vehicles.first(where: { $0.id == "veh_\(s.userId)" }) { sharing = me.isSharingLocation }
            }
        }
    }
}

struct TeamMapView: View {
    @EnvironmentObject var store: FarmNavStore

    var body: some View {
        Map {
            UserAnnotation()
            ForEach(store.vehicles.filter { $0.isSharingLocation && $0.isOnline }) { v in
                Annotation(v.displayName, coordinate: CLLocationCoordinate2D(latitude: v.lat, longitude: v.lng)) {
                    Text(String(v.role.label.prefix(1))).font(.caption.bold()).foregroundStyle(.white)
                        .frame(width: 30, height: 30).background(.orange, in: Circle())
                        .overlay(Circle().stroke(.white, lineWidth: 2))
                }
            }
            ForEach(store.fields) { f in
                Marker(f.name, systemImage: "leaf.fill", coordinate: CLLocationCoordinate2D(latitude: f.entryLat, longitude: f.entryLng)).tint(.green)
            }
        }
        .mapStyle(.hybrid)
    }
}
