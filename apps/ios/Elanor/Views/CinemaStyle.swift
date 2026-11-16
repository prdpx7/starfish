import SwiftUI
import ElanorCore

// Canonical UI_SPEC tokens; no independent Apple palette.
enum ElanorColor {
    static let canvas = Color(red: 22/255, green: 22/255, blue: 22/255)
    static let surface = Color(red: 29/255, green: 29/255, blue: 29/255)
    static let raised = Color(red: 36/255, green: 36/255, blue: 36/255)
    static let ink = Color(red: 245/255, green: 245/255, blue: 241/255)
    static let secondary = Color(red: 184/255, green: 184/255, blue: 184/255)
    static let brand = Color(red: 245/255, green: 197/255, blue: 24/255)
    static let transferProgress = Color(red: 221/255, green: 221/255, blue: 221/255)
    static let success = Color(red: 145/255, green: 199/255, blue: 170/255)
    static let warning = Color(red: 230/255, green: 182/255, blue: 124/255)
    static let error = Color(red: 242/255, green: 163/255, blue: 163/255)
}
struct CinemaPrimary: ButtonStyle {
    func makeBody(configuration: Configuration) -> some View {
        configuration.label.font(.headline).foregroundStyle(Color(red: 21/255, green: 21/255, blue: 21/255))
            .padding(.horizontal, 20).frame(minHeight: 48)
            .background(Color(red: 241/255, green: 241/255, blue: 239/255).opacity(configuration.isPressed ? 0.75 : 1), in: RoundedRectangle(cornerRadius: 6))
    }
}
struct ErrorNotice: View {
    let message: String
    var retry: (() -> Void)?
    init(_ message: String, retry: (() -> Void)? = nil) { self.message = message; self.retry = retry }
    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            Text(message).foregroundStyle(ElanorColor.error)
            if let retry { Button("Try again", action: retry).frame(minHeight: 44) }
        }.accessibilityElement(children: .contain)
    }
}
func metadata(_ item: MediaItem) -> String {
    [item.year.map { $0.stringValue }, item.runtimeTicks.map { "\($0.int64Value / 600_000_000) min" }, item.type == "Series" ? "Series" : nil]
        .compactMap { $0 }.joined(separator: " · ")
}
func checkedTime(_ value: KotlinLong?) -> String {
    guard let value else { return "last known data" }
    return Date(timeIntervalSince1970: Double(value.int64Value) / 1000).formatted(date: .abbreviated, time: .shortened)
}
