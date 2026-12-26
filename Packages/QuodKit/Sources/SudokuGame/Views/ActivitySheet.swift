#if os(iOS)
import LinkPresentation
import UIKit

/// The system share sheet, presented from whatever is on top.
///
/// Rows of the Settings form use this instead of `ShareLink` or a SwiftUI `.sheet`. In that form (a
/// `Form` inside a presented sheet) a `ShareLink` never showed the share sheet on the iOS 27
/// simulator, and a `.sheet` attached to a row closed Settings instead, although `ShareLink` works
/// on the Solved screen. Presenting from the top view controller works in both places.
@MainActor
enum ShareSheet {
    static func present(_ items: [Any]) {
        let scenes = UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }
        let scene = scenes.first { $0.activationState == .foregroundActive } ?? scenes.first
        guard var top = scene?.keyWindow?.rootViewController else { return }
        while let presented = top.presentedViewController, !presented.isBeingDismissed { top = presented }
        let controller = UIActivityViewController(activityItems: items, applicationActivities: nil)
        // Where a popover is used (iPad, Mac), anchor it at the bottom middle of the screen.
        if let popover = controller.popoverPresentationController {
            popover.sourceView = top.view
            popover.sourceRect = CGRect(x: top.view.bounds.midX, y: top.view.bounds.maxY - 1, width: 1, height: 1)
            popover.permittedArrowDirections = []
        }
        top.present(controller, animated: true)
    }
}

/// A picture to share, shown with its title at the top of the sheet.
final class SharedPicture: NSObject, UIActivityItemSource {
    private let image: UIImage
    private let title: String

    init(image: UIImage, title: String) {
        self.image = image
        self.title = title
    }

    func activityViewControllerPlaceholderItem(_: UIActivityViewController) -> Any { image }

    func activityViewController(_: UIActivityViewController, itemForActivityType _: UIActivity.ActivityType?) -> Any? { image }

    func activityViewControllerLinkMetadata(_: UIActivityViewController) -> LPLinkMetadata? {
        let metadata = LPLinkMetadata()
        metadata.title = title
        metadata.iconProvider = NSItemProvider(object: image)
        return metadata
    }
}
#endif
