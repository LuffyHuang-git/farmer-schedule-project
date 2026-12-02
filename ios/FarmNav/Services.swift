import Foundation
import SwiftUI
import AVFoundation
import CoreLocation
import FirebaseFirestore

/// 照片快取：Firestore field_photos → 本機 caches，離線仍可看。
final class PhotoCache {
    static let shared = PhotoCache()
    private let dir: URL = {
        let d = FileManager.default.urls(for: .cachesDirectory, in: .userDomainMask)[0].appendingPathComponent("fsphotos")
        try? FileManager.default.createDirectory(at: d, withIntermediateDirectories: true)
        return d
    }()

    func store(_ data: Data, id: String) { try? data.write(to: dir.appendingPathComponent("\(id).jpg")) }

    func load(uri: String) async -> UIImage? {
        guard uri.hasPrefix("fsphoto://") else { return nil }
        let id = String(uri.dropFirst("fsphoto://".count))
        let file = dir.appendingPathComponent("\(id).jpg")
        if let d = try? Data(contentsOf: file), let img = UIImage(data: d) { return img }
        guard let snap = try? await Firestore.firestore().collection("field_photos").document(id).getDocument(),
              let b64 = snap.data()?["dataBase64"] as? String,
              let data = Data(base64Encoded: b64), let img = UIImage(data: data) else { return nil }
        store(data, id: id)
        return img
    }
}

struct FirestorePhotoView: View {
    let uri: String
    @State private var image: UIImage?
    var body: some View {
        Group {
            if let image { Image(uiImage: image).resizable().scaledToFill() }
            else { Rectangle().fill(.gray.opacity(0.2)).overlay(ProgressView()) }
        }
        .task { image = await PhotoCache.shared.load(uri: uri) }
    }
}

/// 語音播報（繁體中文）。
final class Speaker {
    static let shared = Speaker()
    private let synth = AVSpeechSynthesizer()
    func say(_ text: String) {
        if UserDefaults.standard.object(forKey: "voiceEnabled") as? Bool == false { return }
        let u = AVSpeechUtterance(string: text)
        u.voice = AVSpeechSynthesisVoice(language: "zh-TW")
        u.rate = 0.48
        synth.speak(u)
    }
}

/// 定位（使用中才定位），並回報給隊友。
@MainActor
final class LocationService: NSObject, ObservableObject, CLLocationManagerDelegate {
    @Published var location: CLLocation?
    private let manager = CLLocationManager()
    var onUpdate: ((CLLocation) -> Void)?
    private var lastSent = Date.distantPast

    override init() {
        super.init()
        manager.delegate = self
        manager.desiredAccuracy = kCLLocationAccuracyNearestTenMeters
        manager.distanceFilter = 10
    }

    func start() {
        manager.requestWhenInUseAuthorization()
        manager.startUpdatingLocation()
    }

    func stop() { manager.stopUpdatingLocation() }

    nonisolated func locationManager(_ m: CLLocationManager, didUpdateLocations locs: [CLLocation]) {
        guard let l = locs.last else { return }
        Task { @MainActor in
            self.location = l
            if Date().timeIntervalSince(self.lastSent) > 10 {
                self.lastSent = Date()
                self.onUpdate?(l)
            }
        }
    }
}
