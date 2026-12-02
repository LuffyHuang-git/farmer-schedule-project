import SwiftUI
import MapKit

struct FieldsView: View {
    @EnvironmentObject var store: FarmNavStore

    private var grouped: [(owner: String, fields: [FieldPlot])] {
        Dictionary(grouping: store.fields) { $0.ownerName.isEmpty ? "未指定地主" : $0.ownerName }
            .map { (owner: $0.key, fields: $0.value.sorted { $0.name < $1.name }) }
            .sorted { $0.owner < $1.owner }
    }

    var body: some View {
        NavigationStack {
            List {
                ForEach(grouped, id: \.owner) { group in
                    Section("\(group.owner)（\(group.fields.count) 塊）") {
                        ForEach(group.fields) { f in
                            NavigationLink(value: f) {
                                VStack(alignment: .leading, spacing: 4) {
                                    Text(f.name).font(.headline)
                                    Text(String(format: "%.1f 分", f.areaFen))
                                        .font(.subheadline).foregroundStyle(.secondary)
                                }
                            }
                        }
                    }
                }
            }
            .overlay { if store.fields.isEmpty { Text("尚無農地資料").foregroundStyle(.secondary) } }
            .navigationTitle("農地")
            .navigationDestination(for: FieldPlot.self) { FieldDetailView(field: $0) }
        }
    }
}

struct FieldDetailView: View {
    let field: FieldPlot

    var body: some View {
        List {
            Section("地主") {
                LabeledContent("姓名", value: field.ownerName)
                if !field.ownerPhone.isEmpty {
                    Link("📞 \(field.ownerPhone)", destination: URL(string: "tel:\(field.ownerPhone)")!)
                }
            }
            Section("位置") {
                FieldMapView(field: field).frame(height: 240)
                    .listRowInsets(EdgeInsets())
                Button("🧭 導航到入口") { openNavigation() }
            }
            if !field.notes.isEmpty {
                Section("備註") { Text(field.notes) }
            }
        }
        .navigationTitle(field.name)
    }

    private func openNavigation() {
        let item = MKMapItem(placemark: MKPlacemark(
            coordinate: CLLocationCoordinate2D(latitude: field.entryLat, longitude: field.entryLng)))
        item.name = field.name
        item.openInMaps(launchOptions: [MKLaunchOptionsDirectionsModeKey: MKLaunchOptionsDirectionsModeDriving])
    }
}

struct FieldMapView: View {
    let field: FieldPlot

    var body: some View {
        let entry = CLLocationCoordinate2D(latitude: field.entryLat, longitude: field.entryLng)
        Map(initialPosition: .region(MKCoordinateRegion(
            center: entry, span: MKCoordinateSpan(latitudeDelta: 0.003, longitudeDelta: 0.003)))) {
            if field.polygon.count >= 3 {
                MapPolygon(coordinates: field.polygon.map { CLLocationCoordinate2D(latitude: $0.lat, longitude: $0.lng) })
                    .foregroundStyle(.orange.opacity(0.35))
                    .stroke(.orange, lineWidth: 2)
            }
            Marker("入口", systemImage: "arrow.down.circle.fill", coordinate: entry).tint(.blue)
        }
        .mapStyle(.hybrid)
    }
}
