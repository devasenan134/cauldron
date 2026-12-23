import SwiftUI
import AVFoundation
import UniformTypeIdentifiers

struct KitchenBackup: FileDocument {
    static var readableContentTypes: [UTType] { [.json] }
    var kitchen: KitchenData
    init(kitchen: KitchenData) { self.kitchen = kitchen }
    init(configuration: ReadConfiguration) throws {
        guard let data = configuration.file.regularFileContents else { throw CocoaError(.fileReadCorruptFile) }
        kitchen = try JSONDecoder().decode(KitchenData.self, from: data)
    }
    func fileWrapper(configuration: WriteConfiguration) throws -> FileWrapper {
        FileWrapper(regularFileWithContents: try JSONEncoder().encode(kitchen))
    }
}

struct RecipesView: View {
    @EnvironmentObject private var store: KitchenStore
    @State private var adding = false
    var body: some View {
        NavigationStack {
            List {
                ForEach(store.data.recipes) { recipe in
                    NavigationLink(recipe.title) { RecipeView(recipe: recipe) }
                }
                .onDelete { offsets in
                    let ids = offsets.map { store.data.recipes[$0].id }
                    store.data.recipes.remove(atOffsets: offsets)
                    store.data.plans.removeAll { ids.contains($0.recipeID) }
                    store.save()
                }
            }
            .navigationTitle("Recipes")
            .toolbar { Button("Add") { adding = true } }
            .sheet(isPresented: $adding) { NewRecipeView() }
            .overlay {
                if store.data.recipes.isEmpty {
                    ContentUnavailableView("No recipes yet", systemImage: "book",
                        description: Text("Add a recipe to start cooking."))
                }
            }
        }
    }
}

private struct NewRecipeView: View {
    @EnvironmentObject private var store: KitchenStore
    @Environment(\.dismiss) private var dismiss
    @State private var title = ""
    @State private var ingredients = ""
    @State private var steps = ""
    var body: some View {
        NavigationStack {
            Form {
                TextField("Recipe name", text: $title)
                TextField("Ingredients, one per line", text: $ingredients, axis: .vertical).lineLimit(3...8)
                TextField("Steps, one per line", text: $steps, axis: .vertical).lineLimit(4...12)
            }
            .navigationTitle("New recipe")
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Cancel") { dismiss() } }
                ToolbarItem(placement: .confirmationAction) {
                    Button("Save") {
                        func lines(_ text: String) -> [String] {
                            text.components(separatedBy: .newlines).map { $0.trimmingCharacters(in: .whitespaces) }.filter { !$0.isEmpty }
                        }
                        store.data.recipes.append(CookingRecipe(title: title, ingredients: lines(ingredients), steps: lines(steps)))
                        store.save()
                        dismiss()
                    }.disabled(title.trimmingCharacters(in: .whitespaces).isEmpty)
                }
            }
        }
    }
}

struct RecipeView: View {
    let recipe: CookingRecipe
    @EnvironmentObject private var store: KitchenStore
    @State private var cooking = false
    @State private var date = Date()
    @State private var planning = false
    var body: some View {
        List {
            Section("Ingredients") { ForEach(recipe.ingredients, id: \.self) { Text($0) } }
            Section("Steps") {
                ForEach(Array(recipe.steps.enumerated()), id: \.offset) { index, step in
                    Text("\(index + 1). \(step)")
                }
            }
            Button("Cooking mode") { cooking = true }.disabled(recipe.steps.isEmpty)
            Button("Add to plan") { planning = true }
        }
        .navigationTitle(recipe.title)
        .sheet(isPresented: $cooking) { CookingView(recipe: recipe) }
        .sheet(isPresented: $planning) {
            NavigationStack {
                Form {
                    DatePicker("Cooking time", selection: $date)
                    Button("Save plan") {
                        store.data.plans.append(CookingPlan(recipeID: recipe.id, date: date))
                        store.save()
                        planning = false
                    }
                }.navigationTitle("Plan \(recipe.title)")
                    .toolbar { Button("Close") { planning = false } }
            }
        }
    }
}

private struct CookingView: View {
    let recipe: CookingRecipe
    @Environment(\.dismiss) private var dismiss
    @State private var index = 0
    @State private var voice = AVSpeechSynthesizer()
    var body: some View {
        NavigationStack {
            VStack(alignment: .leading, spacing: 20) {
                ProgressView(value: Double(index + 1), total: Double(max(1, recipe.steps.count)))
                Text("Step \(index + 1) of \(recipe.steps.count)").font(.headline)
                ScrollView { Text(recipe.steps[index]).font(.title).frame(maxWidth: .infinity, alignment: .leading) }
                Button("Read aloud") {
                    voice.stopSpeaking(at: .immediate)
                    voice.speak(AVSpeechUtterance(string: recipe.steps[index]))
                }
                HStack {
                    Button("Previous") { index -= 1 }.disabled(index == 0)
                    Spacer()
                    Button(index == recipe.steps.count - 1 ? "Finish" : "Next step") {
                        if index == recipe.steps.count - 1 { dismiss() } else { index += 1 }
                    }.buttonStyle(.borderedProminent)
                }
            }.padding(24)
                .navigationTitle(recipe.title)
                .toolbar { Button("Close") { dismiss() } }
                .onDisappear { voice.stopSpeaking(at: .immediate) }
        }
    }
}

struct PlanView: View {
    @EnvironmentObject private var store: KitchenStore
    var body: some View {
        NavigationStack {
            List {
                ForEach(store.data.plans.sorted { $0.date < $1.date }) { plan in
                    VStack(alignment: .leading) {
                        Text(store.data.recipes.first { $0.id == plan.recipeID }?.title ?? "Recipe")
                        Text(plan.date, style: .date).font(.caption).foregroundStyle(.secondary)
                    }
                    .swipeActions {
                        Button("Remove", role: .destructive) {
                            store.data.plans.removeAll { $0.id == plan.id }
                            store.save()
                        }
                    }
                }
            }.navigationTitle("Cooking plan")
        }
    }
}

struct FridgeView: View {
    @EnvironmentObject private var store: KitchenStore
    @State private var adding = false
    @State private var name = ""
    @State private var quantity = 1.0
    @State private var unit = ""
    @State private var reorder = 0.0
    @State private var hasExpiry = false
    @State private var expiry = Date()
    private var soon: [FridgeItem] {
        let limit = Calendar.current.date(byAdding: .day, value: 3, to: Date()) ?? Date()
        return store.data.inventory.filter { $0.quantity > 0 && $0.expiresOn.map { $0 <= limit } == true }
    }
    private var suggestions: [CookingRecipe] {
        let names = Set(soon.map { $0.name.lowercased() })
        return store.data.recipes.filter { $0.ingredients.contains { names.contains($0.lowercased()) } }
    }
    var body: some View {
        NavigationStack {
            List {
                ForEach(store.data.inventory) { item in
                    VStack(alignment: .leading) {
                        Text("\(item.name) · \(item.quantity.formatted()) \(item.unit)")
                        if item.quantity <= item.reorderAt {
                            Button("Add to groceries") {
                                store.data.groceries.append(item.name)
                                store.save()
                            }.font(.caption)
                        }
                        if let date = item.expiresOn { Text("Expiry \(date.formatted(date: .abbreviated, time: .omitted))").font(.caption) }
                    }
                    .swipeActions {
                        Button("Remove", role: .destructive) {
                            store.data.inventory.removeAll { $0.id == item.id }
                            store.save()
                        }
                    }
                }
                if !suggestions.isEmpty {
                    Section("Use soon") {
                        ForEach(suggestions) { recipe in
                            NavigationLink(recipe.title) { RecipeView(recipe: recipe) }
                        }
                    }
                }
            }
            .navigationTitle("Fridge")
            .toolbar { Button("Add") { adding = true } }
            .sheet(isPresented: $adding) {
                NavigationStack {
                    Form {
                        TextField("Ingredient name", text: $name)
                        TextField("Quantity", value: $quantity, format: .number).keyboardType(.decimalPad)
                        TextField("Unit", text: $unit)
                        TextField("Reorder at", value: $reorder, format: .number).keyboardType(.decimalPad)
                        Toggle("Record expiry", isOn: $hasExpiry)
                        if hasExpiry { DatePicker("Expiry", selection: $expiry, displayedComponents: .date) }
                        Text("Use the keyboard microphone to dictate an ingredient name.").font(.caption)
                    }
                    .navigationTitle("Stock item")
                    .toolbar {
                        ToolbarItem(placement: .cancellationAction) { Button("Cancel") { adding = false } }
                        ToolbarItem(placement: .confirmationAction) {
                            Button("Save") {
                                store.stocked(FridgeItem(name: name, quantity: quantity, unit: unit, reorderAt: reorder,
                                    stockedOn: Date(), expiresOn: hasExpiry ? expiry : nil))
                                name = ""; quantity = 1; unit = ""; reorder = 0; hasExpiry = false; expiry = Date()
                                adding = false
                            }.disabled(name.trimmingCharacters(in: .whitespaces).isEmpty || quantity < 0 || reorder < 0)
                        }
                    }
                }
            }
        }
    }
}

struct GroceryView: View {
    @EnvironmentObject private var store: KitchenStore
    @State private var name = ""
    var body: some View {
        NavigationStack {
            List {
                HStack {
                    TextField("Grocery item", text: $name)
                    Button("Add") { store.data.groceries.append(name); name = ""; store.save() }.disabled(name.isEmpty)
                }
                ForEach(Array(store.data.groceries.enumerated()), id: \.offset) { _, item in Text(item) }
                    .onDelete { store.data.groceries.remove(atOffsets: $0); store.save() }
            }.navigationTitle("Groceries")
        }
    }
}

struct SettingsView: View {
    @EnvironmentObject private var store: KitchenStore
    @EnvironmentObject private var releases: ReleaseChecker
    @Environment(\.openURL) private var openURL
    @State private var exporting = false
    @State private var importing = false
    var body: some View {
        NavigationStack {
            Form {
                Toggle("Kitchen reminders", isOn: Binding(
                    get: { store.data.reminders },
                    set: { value in Task { await store.setReminders(value) } }
                ))
                Text("Local reminders cover cooking, expiry, low stock and new stocking.")
                Section("Updates") {
                    if let release = releases.available {
                        Button("View \(release.tag_name) on GitHub") { openURL(release.html_url) }
                    }
                    Button("Check for updates") { Task { await releases.check() } }
                }
                Section("Transfer kitchen data") {
                    Button("Export backup") { exporting = true }
                    Button("Import backup") { importing = true }
                    Text("Save a backup to Files or iCloud Drive. Import adds missing records and keeps existing local records.")
                        .font(.caption)
                }
                Text("This development app stores data on this device. Cloud sync is not connected yet.")
                    .foregroundStyle(.secondary)
            }
            .navigationTitle("Settings")
            .fileExporter(isPresented: $exporting, document: KitchenBackup(kitchen: store.data),
                contentType: .json, defaultFilename: "cauldron-kitchen") { result in
                if case .failure = result { store.error = "Could not export backup." }
            }
            .fileImporter(isPresented: $importing, allowedContentTypes: [.json]) { result in
                do {
                    let url = try result.get()
                    let access = url.startAccessingSecurityScopedResource()
                    defer { if access { url.stopAccessingSecurityScopedResource() } }
                    let incoming = try JSONDecoder().decode(KitchenData.self, from: Data(contentsOf: url))
                    let recipeIDs = Set(store.data.recipes.map(\.id))
                    let itemIDs = Set(store.data.inventory.map(\.id))
                    let planIDs = Set(store.data.plans.map(\.id))
                    store.data.recipes.append(contentsOf: incoming.recipes.filter { !recipeIDs.contains($0.id) })
                    store.data.inventory.append(contentsOf: incoming.inventory.filter { !itemIDs.contains($0.id) })
                    let knownRecipes = Set(store.data.recipes.map(\.id))
                    store.data.plans.append(contentsOf: incoming.plans.filter { !planIDs.contains($0.id) && knownRecipes.contains($0.recipeID) })
                    for grocery in incoming.groceries where !store.data.groceries.contains(grocery) {
                        store.data.groceries.append(grocery)
                    }
                    store.save()
                } catch { store.error = "Could not import this backup." }
            }
        }
    }
}
