import SwiftUI

struct ScheduleView: View {
    @EnvironmentObject var store: FarmNavStore
    @State private var date = Date()
    @State private var mode = 0           // 0 聚焦卡片 1 全部清單
    @State private var showConfirm = false
    @State private var showStamp = false
    @State private var showPlanner = false
    @State private var showPickup = false
    @State private var lastSpokenPickup: String?

    private var dateString: String {
        let f = DateFormatter(); f.dateFormat = "yyyy-MM-dd"; return f.string(from: date)
    }
    private var dayTasks: [ScheduleTask] {
        store.tasks.filter { $0.scheduledDate == dateString }.sorted { $0.sortOrder < $1.sortOrder }
    }
    private var current: ScheduleTask? { dayTasks.first { $0.status != .COMPLETED } }

    private var activePickups: [GrainPickupRequest] {
        store.pickups.filter { $0.status != .DONE }
    }

    var body: some View {
        NavigationStack {
            VStack(spacing: 12) {
                DatePicker("日期", selection: $date, displayedComponents: .date).labelsHidden()
                Picker("", selection: $mode) {
                    Text("單塊聚焦").tag(0); Text("全部清單").tag(1)
                }.pickerStyle(.segmented)

                ForEach(activePickups) { PickupBanner(request: $0) }

                if mode == 0 { focus } else { listView }
            }
            .padding(.horizontal)
            .navigationTitle("排程")
            .toolbar {
                if store.isMaintainer {
                    ToolbarItem(placement: .primaryAction) {
                        Button { showPlanner = true } label: { Image(systemName: "plus") }
                    }
                }
            }
            .sheet(isPresented: $showPlanner) { SchedulePlannerView(date: date) }
            .sheet(isPresented: $showPickup) {
                if let t = current, let f = store.field(for: t.fieldId) { PickupRequestSheet(task: t, field: f) }
            }
            .onChange(of: activePickups.first?.id) { _, id in
                guard let id, id != lastSpokenPickup, let r = activePickups.first, r.status == .WAITING else { return }
                lastSpokenPickup = id
                if store.session?.vehicleRole == .GRAIN_TRUCK || store.isMaintainer {
                    let fname = store.field(for: r.fieldId)?.name ?? "農地"
                    Speaker.shared.say("\(r.requesterVehicleName) 在 \(fname) 呼叫載穀，\(r.urgency.label)")
                }
            }
        }
    }

    // MARK: 聚焦模式

    private var focus: some View {
        VStack(spacing: 12) {
            progressHeader
            if let task = current, let field = store.field(for: task.fieldId) {
                card(task: task, field: field)
                    .id(task.id)
                    .transition(.asymmetric(insertion: .move(edge: .trailing), removal: .move(edge: .leading)))
            } else {
                Spacer()
                Text(dayTasks.isEmpty ? "這天沒有排程" : "🎉 今天的工作全部完成！").font(.title2.bold()).foregroundStyle(.secondary)
                Spacer()
            }
        }
        .animation(.easeInOut(duration: 0.35), value: current?.id)
    }

    private func fen(_ ts: [ScheduleTask]) -> Double {
        ts.compactMap { store.field(for: $0.fieldId)?.areaFen }.reduce(0, +)
    }

    private var progressHeader: some View {
        let total = dayTasks.count, done = dayTasks.filter { $0.status == .COMPLETED }.count
        return VStack(alignment: .leading, spacing: 6) {
            ProgressView(value: Double(done), total: Double(max(total, 1))).tint(.green)
            Text("已完成 \(done) / \(total) 塊").font(.footnote).foregroundStyle(.secondary)
        }
    }

    private func card(task: ScheduleTask, field: FieldPlot) -> some View {
        VStack(spacing: 14) {
            Text(field.ownerName).font(.title3).foregroundStyle(.secondary)
            Text(field.name).font(.system(size: 40, weight: .heavy)).minimumScaleFactor(0.5)
            Text("\(task.workType.label) · \(String(format: "%.1f", field.areaFen)) 分").font(.title3)
            HStack {
                Text(String(format: "✅ 已完成 %.1f 分", fen(dayTasks.filter { $0.status == .COMPLETED }))).foregroundStyle(.green)
                Spacer()
                Text(String(format: "⏳ 未完成 %.1f 分", fen(dayTasks.filter { $0.status != .COMPLETED }))).foregroundStyle(.orange)
            }.font(.headline)

            Button { Navigation.open(lat: field.entryLat, lng: field.entryLng) } label: {
                Text("🧭 導航到這塊田").frame(maxWidth: .infinity, minHeight: 50)
            }.buttonStyle(.borderedProminent).tint(.blue)

            HStack {
                if !field.ownerPhone.isEmpty {
                    Link(destination: URL(string: "tel:\(field.ownerPhone)")!) {
                        Label("打給地主", systemImage: "phone").frame(maxWidth: .infinity, minHeight: 44)
                    }.buttonStyle(.bordered)
                }
                Button { showPickup = true } label: {
                    Label("呼叫載稻車", systemImage: "truck.box").frame(maxWidth: .infinity, minHeight: 44)
                }.buttonStyle(.bordered).tint(.orange)
            }

            Button { showConfirm = true } label: {
                Text("✓ 完工").font(.title2.bold()).frame(maxWidth: .infinity, minHeight: 62)
            }
            .buttonStyle(.borderedProminent).tint(.green)
            .confirmationDialog("確定「\(field.name)」已完工？", isPresented: $showConfirm, titleVisibility: .visible) {
                Button("確定完工") { complete(task) }
                Button("取消", role: .cancel) {}
            }

            Button("先跳過，做別塊") { skip(task) }.font(.footnote).foregroundStyle(.secondary)
        }
        .padding(20)
        .background(RoundedRectangle(cornerRadius: 24).fill(Color(.secondarySystemBackground)))
        .overlay {
            if showStamp {
                Text("✓ 已完工！").font(.system(size: 48, weight: .black)).foregroundStyle(.green)
                    .padding().overlay(RoundedRectangle(cornerRadius: 12).stroke(.green, lineWidth: 5))
                    .rotationEffect(.degrees(-12)).transition(.scale)
            }
        }
        .animation(.spring(), value: showStamp)
    }

    private func complete(_ task: ScheduleTask) {
        showStamp = true
        UINotificationFeedbackGenerator().notificationOccurred(.success)
        let nextName: String? = dayTasks.first { $0.id != task.id && $0.status != .COMPLETED }
            .flatMap { store.field(for: $0.fieldId)?.name }
        Task {
            await store.setTaskStatus(task, .COMPLETED)
            try? await Task.sleep(nanoseconds: 600_000_000)
            showStamp = false
            if let n = nextName { Speaker.shared.say("下一塊，\(n)") } else { Speaker.shared.say("今天的工作全部完成，辛苦了") }
        }
    }

    /// 跳過：把這塊移到當天清單最後（不需維護者權限的本機排序，僅維護者可寫回雲端）。
    private func skip(_ task: ScheduleTask) {
        guard store.isMaintainer else { return }
        let ids = dayTasks.map(\.id).filter { $0 != task.id } + [task.id]
        Task { await store.reorderTasks(ids) }
    }

    // MARK: 清單模式

    private var listView: some View {
        List {
            ForEach(dayTasks) { t in
                let f = store.field(for: t.fieldId)
                HStack {
                    VStack(alignment: .leading) {
                        Text(f?.name ?? "（已刪除）").font(.headline)
                        Text("\(f?.ownerName ?? "") · \(t.workType.label)").font(.caption).foregroundStyle(.secondary)
                    }
                    Spacer()
                    Menu {
                        ForEach([TaskStatus.PENDING, .IN_PROGRESS, .COMPLETED], id: \.self) { s in
                            Button(s.label) { Task { await store.setTaskStatus(t, s) } }
                        }
                    } label: {
                        Text(t.status.label).font(.caption.bold()).padding(.horizontal, 10).padding(.vertical, 5)
                            .background(color(t.status).opacity(0.2), in: Capsule()).foregroundStyle(color(t.status))
                    }
                }
            }
            .onMove { from, to in
                guard store.isMaintainer else { return }
                var ids = dayTasks.map(\.id); ids.move(fromOffsets: from, toOffset: to)
                Task { await store.reorderTasks(ids) }
            }
            .onDelete { idx in
                guard store.isMaintainer else { return }
                let ids = idx.map { dayTasks[$0].id }
                Task { for id in ids { await store.deleteTask(id) } }
            }
        }
        .listStyle(.plain)
        .overlay { if dayTasks.isEmpty { Text("這天沒有排程").foregroundStyle(.secondary) } }
        .toolbar { if store.isMaintainer { EditButton() } }
    }

    private func color(_ s: TaskStatus) -> Color {
        switch s { case .PENDING: return .gray; case .IN_PROGRESS: return .orange; case .COMPLETED: return .green }
    }
}

// MARK: - 載稻車

struct PickupBanner: View {
    @EnvironmentObject var store: FarmNavStore
    let request: GrainPickupRequest

    var body: some View {
        let f = store.field(for: request.fieldId)
        VStack(alignment: .leading, spacing: 6) {
            Text("🚛 \(request.requesterVehicleName) 在「\(f?.name ?? "")」\(request.urgency.label)").font(.subheadline.bold())
            Text("\(request.status.label)\(request.carrierVehicleName.map { " · \($0)" } ?? "")").font(.caption)
            HStack {
                if let f { Button("導航過去") { Navigation.open(lat: f.entryLat, lng: f.entryLng) }.buttonStyle(.bordered) }
                if request.status == .WAITING {
                    Button("我去載") { Task { await store.updatePickup(request, status: .EN_ROUTE) } }.buttonStyle(.borderedProminent).tint(.orange)
                }
                Button("已載畢") { Task { await store.updatePickup(request, status: .DONE) } }.buttonStyle(.bordered).tint(.green)
            }.font(.footnote)
        }
        .padding(10).frame(maxWidth: .infinity, alignment: .leading)
        .background(Color.orange.opacity(0.15), in: RoundedRectangle(cornerRadius: 12))
    }
}

struct PickupRequestSheet: View {
    @EnvironmentObject var store: FarmNavStore
    @Environment(\.dismiss) private var dismiss
    let task: ScheduleTask?
    let field: FieldPlot
    @State private var urgency = PickupUrgency.FULL
    @State private var note = ""

    var body: some View {
        NavigationStack {
            Form {
                Section("地點") { Text(field.name) }
                Picker("緊急程度", selection: $urgency) {
                    ForEach(PickupUrgency.allCases, id: \.self) { Text($0.label).tag($0) }
                }.pickerStyle(.inline)
                TextField("備註（選填）", text: $note)
            }
            .navigationTitle("呼叫載稻車")
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("取消") { dismiss() } }
                ToolbarItem(placement: .confirmationAction) {
                    Button("送出") {
                        Task { await store.requestPickup(task: task, fieldId: field.id, urgency: urgency, note: note); dismiss() }
                    }
                }
            }
        }
        .presentationDetents([.medium])
    }
}

// MARK: - 新增排程

struct SchedulePlannerView: View {
    @EnvironmentObject var store: FarmNavStore
    @Environment(\.dismiss) private var dismiss
    let date: Date
    @State private var selected = Set<String>()
    @State private var workType = WorkType.HARVEST
    @State private var season = ""

    private var dateString: String { let f = DateFormatter(); f.dateFormat = "yyyy-MM-dd"; return f.string(from: date) }

    var body: some View {
        NavigationStack {
            List {
                Section {
                    Picker("作業", selection: $workType) { ForEach(WorkType.allCases, id: \.self) { Text($0.label).tag($0) } }
                    TextField("期作（例：2026 二期稻）", text: $season)
                }
                ForEach(store.landowners) { o in
                    let fs = store.fields.filter { $0.landownerId == o.id }
                    if !fs.isEmpty {
                        Section {
                            ForEach(fs) { f in
                                Button { toggle(f.id) } label: {
                                    HStack {
                                        Image(systemName: selected.contains(f.id) ? "checkmark.circle.fill" : "circle")
                                        Text(f.name); Spacer()
                                        Text(String(format: "%.1f 分", f.areaFen)).foregroundStyle(.secondary)
                                    }
                                }.foregroundStyle(.primary)
                            }
                        } header: {
                            HStack {
                                Text(o.name); Spacer()
                                Button("全選") { fs.forEach { selected.insert($0.id) } }.font(.footnote)
                            }
                        }
                    }
                }
            }
            .navigationTitle("新增 \(dateString) 排程")
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("取消") { dismiss() } }
                ToolbarItem(placement: .confirmationAction) {
                    Button("加入（\(selected.count)）") {
                        Task {
                            await store.addTasks(fieldIds: Array(selected), date: dateString,
                                                 cropSeason: season, workType: workType, groupId: store.session?.groupId)
                            dismiss()
                        }
                    }.disabled(selected.isEmpty)
                }
            }
        }
    }

    private func toggle(_ id: String) { if selected.contains(id) { selected.remove(id) } else { selected.insert(id) } }
}
