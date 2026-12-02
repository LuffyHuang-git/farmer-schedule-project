import SwiftUI
import MapKit
import PhotosUI

/// 農地編輯器：手指畫一圈 → 自動簡化成 4 角 → 可拖曳黃色角點微調、藍色入口點。
struct FieldEditorView: View {
    @EnvironmentObject var store: FarmNavStore
    @Environment(\.dismiss) private var dismiss

    let original: FieldPlot?
    var presetOwner: Landowner? = nil

    @State private var name = ""
    @State private var ownerName = ""
    @State private var ownerPhone = ""
    @State private var landownerId: String?
    @State private var notes = ""
    @State private var polygon: [LatLngPoint] = []
    @State private var entry: LatLngPoint?
    @State private var existingPhotos: [String] = []
    @State private var pickerItems: [PhotosPickerItem] = []
    @State private var newImages: [UIImage] = []

    @State private var drawing = false
    @State private var stroke: [LatLngPoint] = []
    @State private var camera: MapCameraPosition = .region(MKCoordinateRegion(
        center: CLLocationCoordinate2D(latitude: 23.7975, longitude: 120.4640),
        span: MKCoordinateSpan(latitudeDelta: 0.004, longitudeDelta: 0.004)))
    @State private var saving = false
    @State private var loaded = false

    private var areaFen: Double { GeoUtils.polygonAreaFen(polygon) }

    var body: some View {
        NavigationStack {
            Form {
                Section("基本資料") {
                    TextField("農地名稱 / 編號", text: $name)
                    Picker("地主", selection: $landownerId) {
                        Text("（手動輸入）").tag(String?.none)
                        ForEach(store.landowners) { Text($0.name).tag(Optional($0.id)) }
                    }
                    .onChange(of: landownerId) { _, id in
                        if let o = store.landowners.first(where: { $0.id == id }) {
                            ownerName = o.name; ownerPhone = o.phone
                            if original == nil { name = suggestedName(for: o.id) }
                        }
                    }
                    if landownerId == nil {
                        TextField("地主姓名", text: $ownerName)
                        TextField("電話", text: $ownerPhone).keyboardType(.phonePad)
                    }
                }

                Section {
                    mapEditor.frame(height: 380).listRowInsets(EdgeInsets())
                    HStack {
                        Button(drawing ? "取消畫圈" : "✏️ 手指畫農地") { drawing.toggle(); stroke = [] }
                            .buttonStyle(.borderedProminent).tint(drawing ? .gray : .orange)
                        Spacer()
                        if !polygon.isEmpty { Button("清除", role: .destructive) { polygon = [] } }
                    }
                    Text(polygon.count >= 3 ? String(format: "面積約 %.2f 分", areaFen) : "按「手指畫農地」，在地圖上沿田埂畫一圈，會自動變成 4 個角。")
                        .font(.footnote).foregroundStyle(.secondary)
                } header: { Text("位置與範圍") }

                Section("備註") { TextField("備註", text: $notes, axis: .vertical) }

                Section("現場照片") {
                    ScrollView(.horizontal) {
                        HStack {
                            ForEach(existingPhotos, id: \.self) { uri in
                                FirestorePhotoView(uri: uri).frame(width: 90, height: 90).clipShape(RoundedRectangle(cornerRadius: 8))
                                    .overlay(alignment: .topTrailing) {
                                        Button { existingPhotos.removeAll { $0 == uri } } label: { Image(systemName: "xmark.circle.fill") }
                                            .foregroundStyle(.white, .red)
                                    }
                            }
                            ForEach(newImages.indices, id: \.self) { i in
                                Image(uiImage: newImages[i]).resizable().scaledToFill()
                                    .frame(width: 90, height: 90).clipShape(RoundedRectangle(cornerRadius: 8))
                            }
                        }
                    }
                    PhotosPicker(selection: $pickerItems, maxSelectionCount: 6, matching: .images) {
                        Label("新增照片", systemImage: "photo.badge.plus")
                    }
                    .onChange(of: pickerItems) { _, items in
                        Task {
                            for it in items {
                                if let d = try? await it.loadTransferable(type: Data.self), let img = UIImage(data: d) { newImages.append(img) }
                            }
                            pickerItems = []
                        }
                    }
                }

                if original == nil, landownerId != nil {
                    Section {
                        Button("存檔並記同地主下一塊") { Task { await save(next: true) } }.disabled(saving || !canSave)
                    }
                }
            }
            .navigationTitle(original == nil ? "新增農地" : "編輯農地")
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("取消") { dismiss() } }
                ToolbarItem(placement: .confirmationAction) {
                    Button("儲存") { Task { await save(next: false) } }.disabled(saving || !canSave)
                }
            }
            .onAppear(perform: loadOnce)
        }
    }

    private var canSave: Bool { !name.trimmingCharacters(in: .whitespaces).isEmpty && entry != nil }

    private func suggestedName(for ownerId: String) -> String {
        "第 \(store.fields.filter { $0.landownerId == ownerId }.count + 1) 塊"
    }

    private func loadOnce() {
        guard !loaded else { return }
        loaded = true
        if let f = original {
            name = f.name; ownerName = f.ownerName; ownerPhone = f.ownerPhone
            landownerId = f.landownerId; notes = f.notes; polygon = f.polygon
            entry = LatLngPoint(lat: f.entryLat, lng: f.entryLng); existingPhotos = f.photoUris
            camera = .region(MKCoordinateRegion(
                center: CLLocationCoordinate2D(latitude: f.entryLat, longitude: f.entryLng),
                span: MKCoordinateSpan(latitudeDelta: 0.003, longitudeDelta: 0.003)))
        } else if let o = presetOwner {
            landownerId = o.id; ownerName = o.name; ownerPhone = o.phone; name = suggestedName(for: o.id)
            if let last = store.fields.first(where: { $0.landownerId == o.id }) {
                entry = LatLngPoint(lat: last.entryLat, lng: last.entryLng)
                camera = .region(MKCoordinateRegion(
                    center: CLLocationCoordinate2D(latitude: last.entryLat, longitude: last.entryLng),
                    span: MKCoordinateSpan(latitudeDelta: 0.004, longitudeDelta: 0.004)))
            }
        }
    }

    private func save(next: Bool) async {
        saving = true
        let owner = store.landowners.first { $0.id == landownerId }
        let c = GeoUtils.centroid(polygon)
        let e = entry ?? c ?? LatLngPoint(lat: 23.7975, lng: 120.4640)
        let f = FieldPlot(
            id: original?.id ?? "", name: name, landownerId: landownerId,
            ownerName: owner?.name ?? ownerName, ownerPhone: owner?.phone ?? ownerPhone,
            entryLat: e.lat, entryLng: e.lng, polygon: polygon,
            areaFen: (polygon.count >= 3 ? (areaFen * 10).rounded() / 10 : original?.areaFen ?? 0),
            notes: notes, photoUris: existingPhotos, updatedAt: 0)
        let ok = await store.upsertField(f, newPhotos: newImages)
        saving = false
        guard ok else { return }
        if next, let o = owner {
            polygon = []; newImages = []; existingPhotos = []; notes = ""
            name = suggestedName(for: o.id)
        } else { dismiss() }
    }

    // MARK: 地圖

    private var mapEditor: some View {
        MapReader { proxy in
            Map(position: $camera) {
                if polygon.count >= 3 {
                    MapPolygon(coordinates: polygon.map(coord)).foregroundStyle(.orange.opacity(0.3)).stroke(.orange, lineWidth: 2)
                }
                if stroke.count >= 2 {
                    MapPolyline(coordinates: stroke.map(coord)).stroke(.red, lineWidth: 3)
                }
                ForEach(Array(polygon.enumerated()), id: \.offset) { i, p in
                    Annotation("", coordinate: coord(p)) {
                        pin(color: .yellow, label: "\(i + 1)")
                            .gesture(DragGesture(coordinateSpace: .named("emap")).onChanged { v in
                                if let c = proxy.convert(v.location, from: .named("emap")), polygon.indices.contains(i) {
                                    polygon[i] = LatLngPoint(lat: c.latitude, lng: c.longitude)
                                }
                            })
                    }
                }
                if let e = entry {
                    Annotation("入口", coordinate: coord(e)) {
                        pin(color: .blue, label: "入")
                            .gesture(DragGesture(coordinateSpace: .named("emap")).onChanged { v in
                                if let c = proxy.convert(v.location, from: .named("emap")) {
                                    entry = LatLngPoint(lat: c.latitude, lng: c.longitude)
                                }
                            })
                    }
                }
            }
            .mapStyle(.hybrid)
            .coordinateSpace(name: "emap")
            .overlay {
                if drawing {
                    Color.black.opacity(0.001)
                        .gesture(DragGesture(minimumDistance: 0, coordinateSpace: .named("emap"))
                            .onChanged { v in
                                if let c = proxy.convert(v.location, from: .named("emap")) {
                                    stroke.append(LatLngPoint(lat: c.latitude, lng: c.longitude))
                                }
                            }
                            .onEnded { _ in finishStroke() })
                }
            }
            .overlay(alignment: .bottomTrailing) {
                if entry == nil || !drawing {
                    Button("📍 設入口於中心") {
                        // 以多邊形重心當預設入口
                        if let c = GeoUtils.centroid(polygon) { entry = c }
                    }
                    .font(.footnote).padding(8).background(.regularMaterial, in: Capsule()).padding(8)
                    .opacity(polygon.count >= 3 ? 1 : 0)
                }
            }
        }
    }

    private func finishStroke() {
        defer { stroke = []; drawing = false }
        guard stroke.count >= 3 else { return }
        polygon = GeoUtils.simplifyStrokeToFourCorners(stroke)
        if entry == nil, let first = polygon.first { entry = first }
    }

    private func coord(_ p: LatLngPoint) -> CLLocationCoordinate2D { CLLocationCoordinate2D(latitude: p.lat, longitude: p.lng) }

    private func pin(color: Color, label: String) -> some View {
        Text(label).font(.caption.bold()).foregroundStyle(.black)
            .frame(width: 30, height: 30).background(color, in: Circle())
            .overlay(Circle().stroke(.white, lineWidth: 2))
    }
}
