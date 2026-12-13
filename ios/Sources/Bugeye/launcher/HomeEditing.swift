import SwiftUI
import UniformTypeIdentifiers

/// A Home box in edit mode: the box with a hide (or restore) badge and a drag handle.
struct EditableBox<Content: View>: View {
    var restores = false
    var lifted = false
    var handleAlignment = Alignment.topTrailing
    let badgeLabel: String
    let onBadge: () -> Void
    @ViewBuilder let content: () -> Content

    var body: some View {
        content()
            .opacity(lifted ? 0.4 : 1)
            .overlay(alignment: handleAlignment) {
                if !restores {
                    Image(systemName: "line.3.horizontal").font(.system(size: 12, weight: .semibold))
                        .foregroundColor(BugeyeTheme.textTertiary).padding(Space.s8).accessibilityHidden(true)
                }
            }
            .overlay(alignment: .topLeading) { badge }
    }

    private var badge: some View {
        Button(action: onBadge) {
            ZStack {
                Circle().fill(restores ? BugeyeTheme.accent : BugeyeTheme.danger)
                Circle().stroke(BugeyeTheme.canvas, lineWidth: 2)
                Image(systemName: restores ? "plus" : "minus").font(.system(size: 11, weight: .heavy))
                    .foregroundColor(restores ? BugeyeTheme.onAccent : .white)
            }
            .frame(width: 22, height: 22)
            .frame(width: Space.touch, height: Space.touch, alignment: .topLeading)
            .contentShape(Rectangle())
        }
        .buttonStyle(PressableStyle())
        .offset(x: -Space.s10, y: -Space.s10)
        .accessibilityLabel(badgeLabel)
    }
}

/// Reorders while the finger is over a box, so the grid opens a gap as it goes.
struct BoxDrop: DropDelegate {
    let id: String
    @Binding var dragging: String?
    let move: (String, String) -> Void
    let onDrop: () -> Void

    func validateDrop(info: DropInfo) -> Bool { dragging != nil }

    func dropEntered(info: DropInfo) {
        guard let dragging, dragging != id else { return }
        move(dragging, id)
    }

    func dropUpdated(info: DropInfo) -> DropProposal? { DropProposal(operation: .move) }

    func performDrop(info: DropInfo) -> Bool {
        dragging = nil
        onDrop()
        return true
    }
}

/// Catches a drop that lands between boxes, so the lifted box doesn't stay faded.
struct DropAnywhere: DropDelegate {
    @Binding var dragging: String?

    func performDrop(info: DropInfo) -> Bool {
        dragging = nil
        return false
    }
}

extension View {
    func draggableBox(
        _ id: String, dragging: Binding<String?>, move: @escaping (String, String) -> Void,
        onDrop: @escaping () -> Void
    ) -> some View {
        onDrag {
            Haptics.confirm()
            dragging.wrappedValue = id
            return NSItemProvider(object: id as NSString)
        }
        .onDrop(of: [UTType.text], delegate: BoxDrop(id: id, dragging: dragging, move: move, onDrop: onDrop))
    }
}

extension View {
    /// A hidden box reads as one element whose action brings it back.
    func restorable(_ label: String, restore: @escaping () -> Void) -> some View {
        accessibilityElement(children: .ignore)
            .accessibilityLabel(label)
            .accessibilityAction(named: "Restore", restore)
    }
}
