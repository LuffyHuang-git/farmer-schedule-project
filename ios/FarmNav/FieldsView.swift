import SwiftUI
import MapKit

struct FieldsView: View {
    @EnvironmentObject var store: FarmNavStore
    @State private var showNewField = false
    @State private var newFieldOwner: Landowner?
    @State private var editingOwner: Landowner?
    @State private var showNewOwner = false
    @State private var search = ""

    private struct OwnerGroup: Identifiable {
        var id: String
        var owner: Landowner?
        var title: String
        var fields: [FieldPlot]
    }

    private var groups: [OwnerGroup] {
        let q = search.trimmingCharacters(in: .whitespaces).lowercased()
        func match(_ f: FieldPlot) -> Bool {
            q.isEmpty || f.name.lowercased().contains(q) || f.ownerName.lowercased().contains(q)
        }
        var result: [OwnerGroup] = store.landowners.map { o in
            OwnerGroup(id: o.id, owner: o, title: o.name,
                  fields: store.fields.filter { $0.landownerId == o.id && match($0) }.sorted { $0.name < $1.name })
        }
        let orphans = store.fields.filter { f in !store.landowners.contains { $0.id == f.landownerId } && match(f) }
        if !orphans.isEmpty { result.append(OwnerGroup(id: "_none", owner: nil, title: "未指定地主", fields: orphans)) }
        return result.filter { !($0.fields.isEmpty && !q.isEmpty) }
    }

    var body: some View {
        NavigationStack {
            List {
                ForEach(groups) { g in
                    Section {
                        ForEach(g.fields) { f in
                            NavigationLink(value: f) {
                                VStack(alignment: .leading, spacing: 4) {
                                    Text(f.name).font(.headline)
                                    Text(String(format: "%.1f 分", f.areaFen)).font(.subheadline).foregroundStyle(.secondary)
                                }
                            }
                        }
                        .onDelete { idx in
                            guard store.isMaintainer else { return }
                            let ids = idx.map { g.fields[$0].id }
                            Task { for id in ids { await store.deleteField(id) } }
                        }
                    } header: {
                        HStack {
                            Text("\(g.title)（\(g.fields.count) 塊 · \(String(format: "%.1f", g.fields.reduce(0) { $0 + $1.areaFen })) 分）")
                            Spacer()
                            if store.isMaintainer, let o = g.owner {
                                Menu {
                                    Button("新增一塊田", systemImage: "plus") { newFieldOwner = o }
                                    Button("編輯地主", systemImage: "pencil") { editingOwner = o }
                                    Button("刪除地主", systemImage: "trash", role: .destructive) { Task { await store.deleteLandowner(o.id) } }
                                } label: { Image(systemName: "ellipsis.circle") }
                            }
                        }
                    }
                }
            }
            .searchable(text: $search, prompt: "搜尋農地或地主")
            .overlay { if store.fields.isEmpty && store.landowners.isEmpty { Text("尚無農地資料").foregroundStyle(.secondary) } }
            .navigationTitle("農地")
            .toolbar {
                if store.isMaintainer {
                    ToolbarItem(placement: .primaryAction) {
                        Menu {
                            Button("新增農地", systemImage: "map") { showNewField = true }
                            Button("新增地主", systemImage: "person.badge.plus") { showNewOwner = true }
                        } label: { Image(systemName: "plus") }
                    }
                }
            }
            .navigationDestination(for: FieldPlot.self) { FieldDetailView(field: $0) }
            .fullScreenCover(isPresented: $showNewField) { FieldEditorView(original: nil) }
            .fullScreenCover(item: $newFieldOwner) { FieldEditorView(original: nil, presetOwner: $0) }
            .sheet(item: $editingOwner) { LandownerEditor(owner: $0) }
            .sheet(isPresented: $showNewOwner) { LandownerEditor(owner: nil) }
        }
    }
}

struct LandownerEditor: View {
    @EnvironmentObject var store: FarmNavStore
    @Environment(\.dismiss) private var dismiss
    let owner: Landowner?
    @State private var name = ""
    @State private var phone = ""

    var body: some View {
        NavigationStack {
            Form {
                TextField("地主姓名", text: $name)
                TextField("電話", text: $phone).keyboardType(.phonePad)
            }
            .navigationTitle(owner == nil ? "新增地主" : "編輯地主")
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("取消") { dismiss() } }
                ToolbarItem(placement: .confirmationAction) {
                    Button("儲存") {
                        Task { await store.upsertLandowner(id: owner?.id, name: name, phone: phone); dismiss() }
                    }.disabled(name.trimmingCharacters(in: .whitespaces).isEmpty)
                }
            }
            .onAppear { name = owner?.name ?? ""; phone = owner?.phone ?? "" }
        }
    }
}

struct FieldDetailView: View {
    @EnvironmentObject var store: FarmNavStore
    @Environment(\.dismiss) private var dismiss
    let field: FieldPlot
    @State private var editing = false
    @State private var confirmDelete = false
    @State private var showPickup = false

    private var current: FieldPlot { store.field(for: field.id) ?? field }

    var body: some View {
        List {
            Section("地主") {
                LabeledContent("姓名", value: current.ownerName)
                if !current.ownerPhone.isEmpty {
                    Link("📞 \(current.ownerPhone)", destination: URL(string: "tel:\(current.ownerPhone)")!)
                }
                LabeledContent("面積", value: String(format: "%.1f 分", current.areaFen))
            }
            Section("位置") {
                FieldMapView(field: current).frame(height: 240).listRowInsets(EdgeInsets())
                Button("🧭 導航到入口") { Navigation.open(lat: current.entryLat, lng: current.entryLng) }
            }
            if !current.notes.isEmpty { Section("備註") { Text(current.notes) } }
            if !current.photoUris.isEmpty {
                Section("現場照片") {
                    ScrollView(.horizontal) {
                        HStack {
                            ForEach(current.photoUris, id: \.self) { uri in
                                FirestorePhotoView(uri: uri).frame(width: 160, height: 120).clipShape(RoundedRectangle(cornerRadius: 10))
                            }
                        }
                    }
                }
            }
            Section {
                Button("🚛 呼叫載稻車") { showPickup = true }
            }
            if store.isMaintainer {
                Section { Button("刪除農地", role: .destructive) { confirmDelete = true } }
            }
        }
        .navigationTitle(current.name)
        .toolbar { if store.isMaintainer { Button("編輯") { editing = true } } }
        .fullScreenCover(isPresented: $editing) { FieldEditorView(original: current) }
        .sheet(isPresented: $showPickup) { PickupRequestSheet(task: nil, field: current) }
        .confirmationDialog("確定刪除「\(current.name)」？相關排程也會一併刪除。", isPresented: $confirmDelete, titleVisibility: .visible) {
            Button("刪除", role: .destructive) { Task { await store.deleteField(current.id); dismiss() } }
        }
    }
}

enum Navigation {
    static func open(lat: Double, lng: Double) {
        if let url = URL(string: "http://maps.apple.com/?daddr=\(lat),\(lng)&dirflg=d") { UIApplication.shared.open(url) }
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
                    .foregroundStyle(.orange.opacity(0.35)).stroke(.orange, lineWidth: 2)
            }
            Marker("入口", systemImage: "arrow.down.circle.fill", coordinate: entry).tint(.blue)
        }
        .mapStyle(.hybrid)
    }
}
