import Foundation
import Testing

@testable import BudsApp

@Suite struct AutoConnectPolicyTests {
    private typealias Decision = AutoConnectPolicy.Decision

    private func decide(
        linkObserved: Bool = false,
        handedOff: Bool = false,
        handOffAge: TimeInterval = .infinity,
        reclaimWindowOpen: Bool = false,
        cooldownElapsed: Bool = true
    ) -> Decision {
        AutoConnectPolicy.decide(AutoConnectPolicy.Input(
            linkObserved: linkObserved,
            handedOff: handedOff,
            handOffAge: handOffAge,
            reclaimWindowOpen: reclaimWindowOpen,
            cooldownElapsed: cooldownElapsed))
    }

    @Test func budsWithoutALinkAreLeftAlone() {
        #expect(decide() == Decision(action: .idle(.notLinked)))
    }

    @Test func linkedBudsAreAttachedWithoutPaging() {
        #expect(decide(linkObserved: true) == Decision(action: .connect(allowPaging: false)))
    }

    @Test func cooldownHoldsEvenALinkedAttach() {
        #expect(
            decide(linkObserved: true, reclaimWindowOpen: true, cooldownElapsed: false)
                == Decision(action: .idle(.coolingDown)))
    }

    @Test func handOffHoldsWhileTheBudsAreAway() {
        #expect(
            decide(handedOff: true, handOffAge: 600)
                == Decision(action: .idle(.handedOffToPhone)))
    }

    @Test func handOffIgnoresTheOldLinkOnItsWayDown() {
        let justAfter = AutoConnectPolicy.handOffGrace - 1
        #expect(
            decide(linkObserved: true, handedOff: true, handOffAge: justAfter)
                == Decision(action: .idle(.handedOffToPhone)))
    }

    @Test func handOffEndsWhenTheBudsLinkAgain() {
        #expect(
            decide(linkObserved: true, handedOff: true, handOffAge: AutoConnectPolicy.handOffGrace)
                == Decision(action: .connect(allowPaging: false), clearsHandOff: true))
    }

    @Test func firmwareWindowAllowsPaging() {
        #expect(
            decide(reclaimWindowOpen: true) == Decision(action: .connect(allowPaging: true)))
    }

    @Test func firmwareWindowDoesNotOverrideAHandOff() {
        #expect(
            decide(handedOff: true, handOffAge: 600, reclaimWindowOpen: true)
                == Decision(action: .idle(.handedOffToPhone)))
    }
}

@Suite struct AudioLinkProbeTests {
    private let buds = AudioLinkProbe.Device(uid: "AA-BB-CC-DD-EE-FF:output", name: "Galaxy Buds4 Pro")

    @Test func matchesTheAddressWhateverItsCaseOrSeparator() {
        #expect(AudioLinkProbe.matches(buds, address: "aa-bb-cc-dd-ee-ff", name: ""))
        #expect(AudioLinkProbe.matches(buds, address: "AA:BB:CC:DD:EE:FF", name: ""))
    }

    @Test func fallsBackToTheName() {
        #expect(AudioLinkProbe.matches(buds, address: "00-11-22-33-44-55", name: "Galaxy Buds4 Pro"))
    }

    @Test func otherDevicesDoNotMatch() {
        #expect(!AudioLinkProbe.matches(buds, address: "00-11-22-33-44-55", name: "Other Buds"))
    }

    @Test func anUnknownAddressAndNameMatchNothing() {
        #expect(!AudioLinkProbe.matches(buds, address: "", name: ""))
    }
}
