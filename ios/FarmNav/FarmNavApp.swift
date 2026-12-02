import SwiftUI
import FirebaseCore

@main
struct FarmNavApp: App {
    @StateObject private var store: FarmNavStore
    @StateObject private var location = LocationService()

    init() {
        FirebaseApp.configure()
        _store = StateObject(wrappedValue: FarmNavStore())
    }

    var body: some Scene {
        WindowGroup {
            RootView().environmentObject(store).environmentObject(location)
        }
    }
}

struct RootView: View {
    @EnvironmentObject var store: FarmNavStore

    var body: some View {
        if store.isLoading {
            ProgressView("載入中…")
        } else if store.session == nil {
            LoginView()
        } else {
            MainTabView()
        }
    }
}

struct MainTabView: View {
    @EnvironmentObject var store: FarmNavStore
    @EnvironmentObject var location: LocationService

    var body: some View {
        TabView {
            ScheduleView()
                .tabItem { Label("排程", systemImage: "calendar") }
            FieldsView()
                .tabItem { Label("農地", systemImage: "map") }
            ProfileView()
                .tabItem { Label("我的", systemImage: "person.circle") }
        }
        .tint(.orange)
        .onAppear {
            location.onUpdate = { loc in
                Task { await store.updateSelfLocation(lat: loc.coordinate.latitude, lng: loc.coordinate.longitude) }
            }
            if let s = store.session, s.vehicleRole != .NONE { location.start() }
        }
    }
}
