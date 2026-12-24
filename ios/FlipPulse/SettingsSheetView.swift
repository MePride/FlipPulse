import SwiftUI

struct SettingsSheetView: View {
    @ObservedObject var store: PulseStore
    @Environment(\.dismiss) private var dismiss

    @State private var nameInput = ""
    @State private var urlInput = ""
    @State private var tokenInput = ""

    var body: some View {
        NavigationStack {
            Form {
                Section("主题风格（4 套可选）") {
                    LazyVGrid(columns: [GridItem(.flexible()), GridItem(.flexible())], spacing: 8) {
                        ForEach(CoverTheme.allCases) { theme in
                            Button {
                                store.setTheme(theme)
                            } label: {
                                Text(theme.displayName)
                                    .font(.system(size: 13, weight: .semibold))
                                    .frame(maxWidth: .infinity)
                                    .padding(.vertical, 10)
                                    .background(
                                        RoundedRectangle(cornerRadius: 10)
                                            .fill(store.theme == theme ? Color.accentColor.opacity(0.22) : Color.secondary.opacity(0.12))
                                    )
                                    .overlay(
                                        RoundedRectangle(cornerRadius: 10)
                                            .stroke(store.theme == theme ? Color.accentColor : Color.clear, lineWidth: 1.5)
                                    )
                            }
                            .buttonStyle(.plain)
                        }
                    }
                    .padding(.vertical, 4)
                }

                Section("多电脑节点（Tailscale · 2 台及以上顶部自动显示多机栏）") {
                    if store.hosts.isEmpty {
                        Text("当前为演示预览数据。添加你的电脑 Tailscale IP（如 100.x.x.x）即可实时监控。")
                            .font(.footnote)
                            .foregroundStyle(.secondary)
                    } else {
                        ForEach(store.states) { st in
                            HStack {
                                Circle()
                                    .fill(st.isOnline ? Color.green : Color.gray)
                                    .frame(width: 8, height: 8)
                                VStack(alignment: .leading, spacing: 2) {
                                    HStack(spacing: 6) {
                                        Text(st.shortName)
                                            .font(.headline)
                                        if st.config.id == store.activeHostId {
                                            Text("当前")
                                                .font(.caption2.bold())
                                                .padding(.horizontal, 6)
                                                .padding(.vertical, 2)
                                                .background(Capsule().fill(Color.accentColor.opacity(0.2)))
                                        }
                                    }
                                    Text("\(st.config.url) · \(st.isOnline ? "R\(st.ramPct)% C\(st.cpuPct)%" : (st.error.isEmpty ? "离线" : st.error))")
                                        .font(.caption)
                                        .foregroundStyle(.secondary)
                                }
                                Spacer()
                                if st.config.id != store.activeHostId {
                                    Button("主控") {
                                        store.selectHost(st.config.id)
                                    }
                                    .buttonStyle(.bordered)
                                    .controlSize(.small)
                                }
                            }
                            .swipeActions {
                                Button(role: .destructive) {
                                    store.removeHost(id: st.config.id)
                                } label: {
                                    Label("删除", systemImage: "trash")
                                }
                            }
                        }
                    }
                }

                Section("添加 / 更新电脑节点") {
                    TextField("别名（如 Mac Studio / MBP M4 / Linux 4090）", text: $nameInput)
                    TextField("Tailscale 地址（如 http://100.x.x.x:9847）", text: $urlInput)
                        .keyboardType(.URL)
                        .textInputAutocapitalization(.never)
                        .autocorrectionDisabled()
                    SecureField("Bearer Token（可选，留空无鉴权）", text: $tokenInput)

                    Button {
                        guard !urlInput.trimmingCharacters(in: .whitespaces).isEmpty else { return }
                        store.addHost(name: nameInput, url: urlInput, token: tokenInput)
                        nameInput = ""
                        urlInput = ""
                        tokenInput = ""
                    } label: {
                        Label("添加并同步", systemImage: "plus.circle.fill")
                            .frame(maxWidth: .infinity)
                    }
                    .disabled(urlInput.trimmingCharacters(in: .whitespaces).isEmpty)
                }

                Section("iPhone Duo 帐篷常亮与护屏") {
                    Toggle("帐篷模式常亮不熄屏", isOn: Binding(
                        get: { store.keepAwake },
                        set: { store.setKeepAwake($0) }
                    ))
                    Toggle("OLED 防烧屏保护（无感漂移 + 柔光护屏 + 定时休整）", isOn: Binding(
                        get: { store.burnInGuard },
                        set: { store.setBurnInGuard($0) }
                    ))
                }
            }
            .navigationTitle("FlipPulse 设置")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button("完成") { dismiss() }
                }
            }
        }
    }
}
