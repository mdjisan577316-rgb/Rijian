import Shared
import SwiftUI

@main
struct RijianApp: App {
    var body: some Scene {
        WindowGroup {
            ComposeView().ignoresSafeArea()
        }
    }
}

private struct ComposeView: UIViewControllerRepresentable {
    func makeCoordinator() -> IosHost { IosHost() }

    func makeUIViewController(context: Context) -> UIViewController {
        let host = context.coordinator
        let controller = IosHostKt.MainViewController(host: host, demoEnabled: _isDebugAssertConfiguration())
        host.presenter = controller
        return controller
    }

    func updateUIViewController(_ controller: UIViewController, context: Context) {}
}
