import AVFoundation
import ExpoModulesCore

/// 전화 등으로 오디오 세션이 끊기기 시작하면 JS 에 알린다.
public class AudioInterruptionModule: Module {
  private var observer: NSObjectProtocol?

  public func definition() -> ModuleDefinition {
    Name("AudioInterruption")

    Events("onInterrupt")

    OnCreate {
      observer = NotificationCenter.default.addObserver(
        forName: AVAudioSession.interruptionNotification, object: nil, queue: .main
      ) { [weak self] note in
        guard
          let raw = note.userInfo?[AVAudioSessionInterruptionTypeKey] as? UInt,
          AVAudioSession.InterruptionType(rawValue: raw) == .began
        else { return }
        self?.sendEvent("onInterrupt")
      }
    }

    OnDestroy {
      if let observer { NotificationCenter.default.removeObserver(observer) }
      observer = nil
    }
  }
}
