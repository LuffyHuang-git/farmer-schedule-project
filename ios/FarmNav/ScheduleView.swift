import SwiftUI

/// 單一任務聚焦卡片：一次只顯示「現在要去的那一塊」。
struct ScheduleView: View {
    @EnvironmentObject var store: FarmNavStore
    @State private var showConfirm = false
    @State private var showStamp = false

    private var todayString: String {
        let f = DateFormatter()
        f.dateFormat = "yyyy-MM-dd"
        return f.string(from: Date())
    }

    private var todayTasks: [ScheduleTask] {
        store.tasks.filter { $0.scheduledDate == todayString }
    }

    private var current: ScheduleTask? {
        todayTasks.first { $0.status != .COMPLETED }
    }

    var body: some View {
        NavigationStack {
            VStack(spacing: 16) {
                progressHeader
                if let task = current, let field = store.field(for: task.fieldId) {
                    focusCard(task: task, field: field)
                        .id(task.id)
                        .transition(.asymmetric(insertion: .move(edge: .trailing), removal: .move(edge: .leading)))
                } else {
                    Spacer()
                    Text(todayTasks.isEmpty ? "今天沒有排程" : "🎉 今天的工作全部完成！")
                        .font(.title2.bold()).foregroundStyle(.secondary)
                    Spacer()
                }
            }
            .padding()
            .animation(.easeInOut(duration: 0.35), value: current?.id)
            .navigationTitle("今日排程")
        }
    }

    private var progressHeader: some View {
        let total = todayTasks.count
        let done = todayTasks.filter { $0.status == .COMPLETED }.count
        return VStack(alignment: .leading, spacing: 6) {
            ProgressView(value: total == 0 ? 0 : Double(done), total: Double(max(total, 1)))
                .tint(.green)
            Text("已完成 \(done) / \(total) 塊").font(.footnote).foregroundStyle(.secondary)
        }
    }

    private func focusCard(task: ScheduleTask, field: FieldPlot) -> some View {
        let doneFen = todayTasks.filter { $0.status == .COMPLETED }
            .compactMap { store.field(for: $0.fieldId)?.areaFen }.reduce(0, +)
        let pendingFen = todayTasks.filter { $0.status != .COMPLETED }
            .compactMap { store.field(for: $0.fieldId)?.areaFen }.reduce(0, +)

        return VStack(spacing: 14) {
            Text(field.ownerName).font(.title3).foregroundStyle(.secondary)
            Text(field.name).font(.system(size: 40, weight: .heavy))
            Text("\(task.workType.label) · \(String(format: "%.1f", field.areaFen)) 分")
                .font(.title3)

            HStack {
                Text(String(format: "✅ 已完成 %.1f 分", doneFen)).foregroundStyle(.green)
                Spacer()
                Text(String(format: "⏳ 未完成 %.1f 分", pendingFen)).foregroundStyle(.orange)
            }
            .font(.headline)

            Button { openNavigation(field) } label: {
                Text("🧭 導航到這塊田").frame(maxWidth: .infinity, minHeight: 52)
            }
            .buttonStyle(.borderedProminent).tint(.blue)

            Button { showConfirm = true } label: {
                Text("✓ 完工").font(.title2.bold()).frame(maxWidth: .infinity, minHeight: 64)
            }
            .buttonStyle(.borderedProminent).tint(.green)
            .confirmationDialog("確定「\(field.name)」已完工？", isPresented: $showConfirm, titleVisibility: .visible) {
                Button("確定完工") {
                    showStamp = true
                    Task {
                        await store.completeTask(task)
                        try? await Task.sleep(nanoseconds: 600_000_000)
                        showStamp = false
                    }
                }
                Button("取消", role: .cancel) {}
            }
        }
        .padding(20)
        .background(RoundedRectangle(cornerRadius: 24).fill(Color(.secondarySystemBackground)))
        .overlay {
            if showStamp {
                Text("✓ 已完工！")
                    .font(.system(size: 48, weight: .black)).foregroundStyle(.green)
                    .padding().overlay(RoundedRectangle(cornerRadius: 12).stroke(.green, lineWidth: 5))
                    .rotationEffect(.degrees(-12)).transition(.scale)
            }
        }
        .animation(.spring(), value: showStamp)
    }

    private func openNavigation(_ field: FieldPlot) {
        let urlStr = "http://maps.apple.com/?daddr=\(field.entryLat),\(field.entryLng)&dirflg=d"
        if let url = URL(string: urlStr) { UIApplication.shared.open(url) }
    }
}
