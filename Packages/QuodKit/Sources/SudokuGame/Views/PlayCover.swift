#if os(iOS)
import SwiftUI

/// A puzzle on screen: presented full screen over the tabs, so opening one never has to swap the
/// tab bar or the navigation bar mid-push (both used to jump). On iOS 18 the board zooms out of the
/// card that opened it and back into it on close.
struct PlayCover: View {
    let route: PlayRoute
    let zoom: Namespace.ID
    let sourceID: String

    var body: some View {
        NavigationStack {
            PlayHost(route: route)
                .id(route.id)
        }
        // A drag on the board must never close the puzzle; Back does.
        .interactiveDismissDisabled()
        .zoomTransition(sourceID, in: zoom)
    }
}

extension View {
    /// Marks the view a puzzle zooms out of (iOS 18 and later; elsewhere the cover slides up).
    @ViewBuilder
    func zoomSource(_ id: String, in namespace: Namespace.ID) -> some View {
        if #available(iOS 18, *) {
            matchedTransitionSource(id: id, in: namespace)
        } else {
            self
        }
    }

    @ViewBuilder
    func zoomTransition(_ id: String, in namespace: Namespace.ID) -> some View {
        if #available(iOS 18, *) {
            navigationTransition(.zoom(sourceID: id, in: namespace))
        } else {
            self
        }
    }
}
#endif
