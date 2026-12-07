import Bugeye
import SwiftUI

// "Fernway", a small shop the product video records. Launch with -demo to see it.
enum Demo {
    static let isOn = ProcessInfo.processInfo.arguments.contains("-demo")
    static let accent = Color(red: 0.984, green: 0.573, blue: 0.235)
    static let ink = Color(red: 0.055, green: 0.055, blue: 0.118)

    /// Moves the app's clock to about 9:41, so the times Bugeye shows match the status bar.
    static func pinClock() {
        let now = Int(Date().timeIntervalSince1970) % 86_400
        var offset = (9 * 3600 + 41 * 60 - now) / 60 * 60
        if offset <= -12 * 3600 { offset += 86_400 }
        if offset > 14 * 3600 { offset -= 86_400 }
        if let zone = TimeZone(secondsFromGMT: offset) { NSTimeZone.default = zone }
    }

    static func color(_ hex: UInt32) -> Color {
        Color(
            red: Double(hex >> 16 & 0xFF) / 255, green: Double(hex >> 8 & 0xFF) / 255,
            blue: Double(hex & 0xFF) / 255)
    }

    static func argument(after flag: String) -> String? {
        let arguments = ProcessInfo.processInfo.arguments
        guard let index = arguments.firstIndex(of: flag), index + 1 < arguments.count else { return nil }
        return arguments[index + 1]
    }

    @MainActor static func install() {
        pinClock()
        URLProtocol.registerClass(DemoBackend.self)
        DemoSessions.routeThroughBackend()
        // -demoAccent RRGGBB stands in for another host app's accent colour.
        let hex = argument(after: "-demoAccent").flatMap { UInt32($0, radix: 16) }
        Bugeye.install {
            $0.badgeText = "Debug"
            $0.accent = hex.map(color) ?? accent
        }
        // Fernway's own settings, flags and links, for the tools that list them.
        let defaults = UserDefaults.standard
        defaults.set("USD", forKey: "currency")
        defaults.set(true, forKey: "onboarding_done")
        defaults.set("c-3317", forKey: "cart_id")
        defaults.set("WINTER24", forKey: "last_coupon")
        defaults.set(defaults.integer(forKey: "launch_count") + 1, forKey: "launch_count")
        Bugeye.setGlobalProperties(["app_version": "2.4.0", "platform": "ios"])
        Bugeye.registerFlags([
            Flag(key: "express_checkout", title: "Express checkout", summary: "One tap to pay with the saved card."),
            Flag(
                key: "new_search", title: "New search", summary: "Typo-tolerant product search.", defaultEnabled: true),
            Flag(key: "winter_sale", title: "Winter sale banner", defaultEnabled: true)
        ])
        Bugeye.setLinks([
            DevLink(title: "Camp stove", url: "fernway://product/p-412"),
            DevLink(title: "Cart", url: "fernway://cart"),
            DevLink(title: "Order o-9921", url: "fernway://orders/o-9921"),
            DevLink(title: "Winter sale", url: "https://fernway.example/sale/winter")
        ])
        if ProcessInfo.processInfo.arguments.contains("-demoCrash") {
            DispatchQueue.main.asyncAfter(deadline: .now() + 1.2) { CheckoutFlow.applyCoupon("WINTER24") }
        }
    }
}

struct DemoProduct: Decodable, Identifiable {
    let id: String
    let name: String
    let price: Double
    let colour: String
    let inStock: Bool
}

private struct ProductPage: Decodable { let items: [DemoProduct] }
private struct Cart: Decodable {
    struct Line: Decodable { let qty: Int }
    let items: [Line]
    let subtotal: Double
}
private struct Order: Decodable { let orderId: String }

@MainActor
final class DemoShopModel: ObservableObject {
    enum Banner: Equatable {
        case placed(String)
        case failed(Int)
    }

    @Published var products: [DemoProduct] = []
    @Published var itemCount = 0
    @Published var subtotal = 0.0
    @Published var banner: Banner?
    @Published var isPlacing = false
    private var started = false

    func start() {
        guard !started else { return }
        started = true
        Bugeye.logEvent("app_open", properties: ["cold": true], category: "lifecycle")
        Bugeye.logEvent("screen_view", properties: ["screen": "home"], category: "navigation")
        Bugeye.logEvent(
            "add_to_cart", properties: ["product": "p-204", "price": 129.0, "currency": "USD", "qty": 1],
            category: "commerce",
            deliveries: [
                EventDelivery(destination: "Analytics"),
                EventDelivery(destination: "Warehouse", status: .sentWithChanges, droppedKeys: ["currency"])
            ])
        get("/v1/session")
        get("/v1/products?page=1&limit=20") { [weak self] data, _ in
            if let page = try? JSONDecoder().decode(ProductPage.self, from: data) { self?.products = page.items }
        }
        get("/v1/cart") { [weak self] data, _ in
            guard let cart = try? JSONDecoder().decode(Cart.self, from: data) else { return }
            self?.itemCount = cart.items.reduce(0) { $0 + $1.qty }
            self?.subtotal = cart.subtotal
        }
        after(0.5) { self.post("/v1/events", #"{"events":["app_open","home_view","cart_view"]}"#) }
        after(0.8) { self.get("/v1/promos/winter") }
        // A little traffic keeps arriving while the tools are open.
        let feedAt = Demo.argument(after: "-demoFeedAt").flatMap(Double.init) ?? 4
        after(feedAt) { self.get("/v1/stores/nearby?lat=38.72&lng=-9.14") }
        after(feedAt + 1.4) { self.get("/v1/recommendations?for=u-2048") }
        after(feedAt + 2.6) { self.post("/v1/wishlist", #"{"productId":"p-412"}"#) }
        after(feedAt + 3.8) { self.get("/v1/inventory?ids=p-101,p-204,p-412,p-518") }
        after(feedAt + 5.6) { self.get("/v1/reviews?product=p-204") }
    }

    func placeOrder() {
        Bugeye.logEvent("checkout_started", properties: ["cartId": "c-3317", "total": 177.0], category: "commerce")
        isPlacing = true
        banner = nil
        post("/v1/checkout", #"{"cartId":"c-3317","paymentMethod":"card","coupon":null}"#) { [weak self] data, status in
            guard let self else { return }
            self.isPlacing = false
            withAnimation(.spring(response: 0.45, dampingFraction: 0.85)) {
                if status == 200, let order = try? JSONDecoder().decode(Order.self, from: data) {
                    self.banner = .placed(order.orderId)
                } else {
                    self.banner = .failed(status)
                }
            }
            let shown = self.banner
            self.after(4) {
                guard self.banner == shown else { return }
                withAnimation(.easeOut(duration: 0.3)) { self.banner = nil }
            }
        }
    }

    private func after(_ seconds: Double, _ work: @escaping @MainActor () -> Void) {
        Task { @MainActor in
            try? await Task.sleep(nanoseconds: UInt64(seconds * 1_000_000_000))
            work()
        }
    }

    private func get(_ path: String, then: ((Data, Int) -> Void)? = nil) {
        send(URLRequest(url: URL(string: "https://\(DemoBackend.host)\(path)")!), then: then)
    }

    private func post(_ path: String, _ json: String, then: ((Data, Int) -> Void)? = nil) {
        var request = URLRequest(url: URL(string: "https://\(DemoBackend.host)\(path)")!)
        request.httpMethod = "POST"
        request.setValue("application/json", forHTTPHeaderField: "Content-Type")
        request.httpBody = Data(json.utf8)
        send(request, then: then)
    }

    private func send(_ request: URLRequest, then: ((Data, Int) -> Void)?) {
        var request = request
        request.setValue("Bearer fw_live_7Hq2kD9xLm", forHTTPHeaderField: "Authorization")
        request.setValue("Fernway/2.4.0 iOS", forHTTPHeaderField: "User-Agent")
        URLSession.shared.dataTask(with: request) { data, response, _ in
            let status = (response as? HTTPURLResponse)?.statusCode ?? 0
            DispatchQueue.main.async { then?(data ?? Data(), status) }
        }.resume()
    }
}

struct DemoShopView: View {
    @StateObject private var model = DemoShopModel()
    private let columns = [GridItem(.flexible(), spacing: 14), GridItem(.flexible(), spacing: 14)]

    var body: some View {
        NavigationView {
            ScrollView {
                VStack(alignment: .leading, spacing: 26) {
                    featured
                    VStack(alignment: .leading, spacing: 14) {
                        Text("Popular this week").font(.title3.weight(.semibold))
                        LazyVGrid(columns: columns, spacing: 14) {
                            ForEach(model.products) { ProductTile(product: $0) }
                        }
                    }
                }
                .padding(.horizontal, 20).padding(.top, 6).padding(.bottom, 24)
            }
            .navigationTitle("Fernway")
            .safeAreaInset(edge: .bottom) { cartBar }
            .overlay(alignment: .top) { banner }
        }
        .navigationViewStyle(.stack)
        .tint(Demo.accent)
        .onAppear {
            Bugeye.markFullyDrawn()
            model.start()
        }
    }

    private var featured: some View {
        ZStack(alignment: .bottomLeading) {
            RoundedRectangle(cornerRadius: 26, style: .continuous)
                .fill(
                    LinearGradient(
                        colors: [Color(red: 1, green: 0.85, blue: 0.68), Demo.accent],
                        startPoint: .topLeading, endPoint: .bottomTrailing))
            Image(systemName: "mountain.2.fill")
                .font(.system(size: 92, weight: .regular))
                .foregroundColor(.white.opacity(0.55))
                .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topTrailing)
                .padding(22)
            VStack(alignment: .leading, spacing: 4) {
                Text("NEW SEASON").font(.caption.weight(.semibold)).kerning(0.8).opacity(0.65)
                Text("Winter trail kit").font(.title2.weight(.bold))
                Text("Warm layers for short days").font(.subheadline).opacity(0.75)
            }
            .foregroundColor(Demo.ink)
            .padding(22)
        }
        .frame(height: 188)
    }

    private var cartBar: some View {
        HStack {
            VStack(alignment: .leading, spacing: 2) {
                Text(model.itemCount == 1 ? "1 item" : "\(model.itemCount) items")
                    .font(.footnote).foregroundColor(.secondary)
                Text(model.subtotal, format: .currency(code: "USD")).font(.headline)
            }
            Spacer()
            Button(action: model.placeOrder) {
                Text(model.isPlacing ? "Placing…" : "Place order")
                    .font(.headline).foregroundColor(Demo.ink)
                    .padding(.horizontal, 26).frame(height: 50)
                    .background(Demo.accent, in: Capsule())
            }
            .accessibilityIdentifier("demo.placeOrder")
        }
        .padding(.horizontal, 20).padding(.vertical, 12)
        .background(.bar)
    }

    @ViewBuilder private var banner: some View {
        if let banner = model.banner {
            HStack(spacing: 10) {
                switch banner {
                case .placed(let id):
                    Image(systemName: "checkmark.circle.fill").foregroundColor(.green)
                    Text("Order \(id) confirmed")
                case .failed(let status):
                    Image(systemName: "exclamationmark.triangle.fill").foregroundColor(.red)
                    Text("Payment failed · \(status)")
                }
            }
            .font(.subheadline.weight(.semibold))
            .padding(.horizontal, 18).padding(.vertical, 12)
            .background(.regularMaterial, in: Capsule())
            .shadow(color: .black.opacity(0.12), radius: 16, y: 6)
            .padding(.top, 6)
            .transition(.move(edge: .top).combined(with: .opacity))
            .accessibilityIdentifier("demo.banner")
        }
    }
}

private struct ProductTile: View {
    let product: DemoProduct

    private var look: (symbol: String, tint: Color) {
        switch product.colour {
        case "sand": return ("bag.fill", Color(red: 0.95, green: 0.89, blue: 0.80))
        case "slate": return ("cloud.rain.fill", Color(red: 0.86, green: 0.89, blue: 0.94))
        case "ember": return ("flame.fill", Color(red: 1.0, green: 0.87, blue: 0.80))
        default: return ("backpack.fill", Color(red: 0.86, green: 0.92, blue: 0.84))
        }
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            RoundedRectangle(cornerRadius: 20, style: .continuous)
                .fill(look.tint)
                .frame(height: 128)
                .overlay(Image(systemName: look.symbol).font(.system(size: 40)).foregroundColor(Demo.ink.opacity(0.7)))
            VStack(alignment: .leading, spacing: 2) {
                Text(product.name).font(.subheadline.weight(.semibold))
                Text(product.inStock ? product.price.formatted(.currency(code: "USD")) : "Sold out")
                    .font(.subheadline).foregroundColor(.secondary)
            }
        }
    }
}

enum CheckoutFlow {
    // The crash the tour shows in Crashes, with a stack worth reading.
    static func applyCoupon(_ code: String) {
        let discounted = CartStore.discountedTotal(code: code)
        print("discounted to \(discounted)")
    }
}

enum CartStore {
    static func discountedTotal(code: String) -> Double {
        NSException(
            name: .invalidArgumentException, reason: "Coupon \(code) applied to an empty cart (c-3317)",
            userInfo: nil
        ).raise()
        return 0
    }
}
