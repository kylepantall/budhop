import Foundation

/// What an automatic (nobody clicked anything) connect may do.
///
/// The rule: on its own, the Mac only attaches the control channel to a link
/// that already exists. It never pages the buds to create one, because buds
/// that are on the phone answer the page and the Mac takes them back. Paging
/// is for a person's own request (Connect, "Connect on Mac") and for the
/// short window after a firmware update, when the buds reboot and have to be
/// picked up again.
///
/// Kept free of Bluetooth so the decision can be tested without hardware.
enum AutoConnectPolicy {
    /// How long after a hand-off a link to the Mac is still taken for the old
    /// one on its way down, rather than the buds coming back.
    static let handOffGrace: TimeInterval = 10

    struct Input: Equatable {
        /// macOS already holds a link to the buds.
        var linkObserved: Bool
        /// The user sent the buds to the phone.
        var handedOff: Bool
        /// Seconds since that hand-off; ignored unless `handedOff`.
        var handOffAge: TimeInterval
        /// The buds are expected back on their own (after a firmware update).
        var reclaimWindowOpen: Bool
        /// The last automatic attempt is far enough in the past.
        var cooldownElapsed: Bool
    }

    enum IdleReason: Equatable {
        case coolingDown
        case handedOffToPhone
        case notLinked
    }

    enum Action: Equatable {
        case idle(IdleReason)
        case connect(allowPaging: Bool)
    }

    struct Decision: Equatable {
        var action: Action
        /// The buds linked to this Mac again after a hand-off, so the hand-off
        /// is over.
        var clearsHandOff = false
    }

    static func decide(_ input: Input) -> Decision {
        guard input.cooldownElapsed else { return Decision(action: .idle(.coolingDown)) }
        var clearsHandOff = false
        if input.handedOff {
            guard input.linkObserved, input.handOffAge >= handOffGrace else {
                return Decision(action: .idle(.handedOffToPhone))
            }
            clearsHandOff = true
        }
        if input.linkObserved {
            return Decision(action: .connect(allowPaging: false), clearsHandOff: clearsHandOff)
        }
        if input.reclaimWindowOpen {
            return Decision(action: .connect(allowPaging: true))
        }
        return Decision(action: .idle(.notLinked))
    }
}
