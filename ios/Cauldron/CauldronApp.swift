import SwiftUI
import UserNotifications

struct GitHubRelease: Decodable {
    let tag_name: String
    let html_url: URL
}

@MainActor
final class ReleaseChecker: ObservableObject {
    @Published var available: GitHubRelease?
    func check() async {
        do {
            let url = URL(string: "https://api.github.com/repos/devasenan134/cauldron/releases?per_page=30")!
            let (data, _) = try await URLSession.shared.data(from: url)
            let releases = try JSONDecoder().decode([GitHubRelease].self, from: data)
            let current = Bundle.main.infoDictionary?["CFBundleShortVersionString"] as? String ?? "0.1.0"
            available = releases.first {
                guard $0.tag_name.hasPrefix("ios-v") else { return false }
                return String($0.tag_name.dropFirst(5)).compare(current, options: .numeric) == .orderedDescending
            }
        } catch { /* Keep the local kitchen available when offline. */ }
    }
}

struct CookingRecipe: Identifiable, Codable {
    var id = UUID()
    var title: String
    var ingredients: [String]
    var steps: [String]
}

struct FridgeItem: Identifiable, Codable {
    var id = UUID()
    var name: String
    var quantity: Double
    var unit: String
    var reorderAt: Double
    var stockedOn: Date
    var expiresOn: Date?
}

struct CookingPlan: Identifiable, Codable {
    var id = UUID()
    var recipeID: UUID
    var date: Date
}

struct KitchenData: Codable {
    var recipes: [CookingRecipe] = []
    var inventory: [FridgeItem] = []
    var plans: [CookingPlan] = []
    var groceries: [String] = []
    var reminders = false
}

@MainActor
final class KitchenStore: ObservableObject {
    @Published var data = KitchenData()
    @Published var error: String?
    private let file = URL.documentsDirectory.appending(path: "cauldron-kitchen.json")

    init() {
        guard FileManager.default.fileExists(atPath: file.path) else { return }
        do {
            data = try JSONDecoder().decode(KitchenData.self, from: Data(contentsOf: file))
        } catch {
            self.error = "Could not read the saved kitchen data."
        }
    }

    func save() {
        do {
            try JSONEncoder().encode(data).write(to: file, options: .atomic)
            if data.reminders { scheduleReminders() }
        } catch {
            self.error = "Could not save kitchen data."
        }
    }

    func setReminders(_ enabled: Bool) async {
        if enabled {
            do {
                let granted = try await UNUserNotificationCenter.current().requestAuthorization(options: [.alert, .sound])
                guard granted else { error = "Notifications were not allowed."; return }
            } catch { self.error = "Could not request notifications."; return }
        }
        data.reminders = enabled
        if !enabled { UNUserNotificationCenter.current().removeAllPendingNotificationRequests() }
        save()
    }

    private func scheduleReminders() {
        let center = UNUserNotificationCenter.current()
        center.removeAllPendingNotificationRequests()
        let now = Date()
        func schedule(_ id: String, _ message: String, _ date: Date) {
            guard date > now else { return }
            let content = UNMutableNotificationContent()
            content.title = "Cauldron kitchen reminder"
            content.body = message
            content.sound = .default
            let parts = Calendar.current.dateComponents([.year, .month, .day, .hour, .minute], from: date)
            center.add(UNNotificationRequest(identifier: id, content: content,
                trigger: UNCalendarNotificationTrigger(dateMatching: parts, repeats: false)))
        }
        for plan in data.plans {
            if let recipe = data.recipes.first(where: { $0.id == plan.recipeID }) {
                schedule("cook-\(plan.id)", "\(recipe.title) is on your cooking plan.", plan.date)
            }
        }
        for item in data.inventory {
            if let expiry = item.expiresOn,
               let soon = Calendar.current.date(byAdding: .day, value: -3, to: expiry) {
                schedule("expiry-\(item.id)", "\(item.name) is approaching its recorded expiry.", soon)
            }
        }
    }

    func stocked(_ item: FridgeItem) {
        data.inventory.append(item)
        save()
        if data.reminders {
            let content = UNMutableNotificationContent()
            content.title = "Cauldron kitchen reminder"
            content.body = item.quantity <= item.reorderAt
                ? "\(item.name) is running low. Consider adding it to groceries."
                : "\(item.name) was stocked."
            UNUserNotificationCenter.current().add(UNNotificationRequest(
                identifier: UUID().uuidString, content: content, trigger: nil))
        }
    }
}

@main
struct CauldronApp: App {
    @StateObject private var store = KitchenStore()
    @StateObject private var releases = ReleaseChecker()
    var body: some Scene {
        WindowGroup {
            TabView {
                RecipesView().tabItem { Label("Recipes", systemImage: "book") }
                PlanView().tabItem { Label("Plan", systemImage: "calendar") }
                FridgeView().tabItem { Label("Fridge", systemImage: "refrigerator") }
                GroceryView().tabItem { Label("Grocery", systemImage: "cart") }
                SettingsView().tabItem { Label("Settings", systemImage: "gearshape") }
            }
            .environmentObject(store)
            .environmentObject(releases)
            .task { await releases.check() }
            .alert("Cauldron", isPresented: Binding(
                get: { store.error != nil }, set: { if !$0 { store.error = nil } }
            )) { Button("OK") { store.error = nil } } message: { Text(store.error ?? "") }
        }
    }
}
