import Foundation
import Darwin
import os

struct ThreadInfo: Identifiable, Equatable {
    /// System-wide thread id (stable for the thread's life, unlike a Mach port name).
    let id: UInt64
    let name: String
    /// Share of one core, 0–100. App total can exceed 100 on a multi-core device.
    let cpuPercent: Double
    let state: String
    let isMain: Bool
}

struct StackFrame: Equatable {
    let index: Int
    let address: UInt
    /// Binary the frame is in, e.g. `MyApp.debug.dylib`, `UIKitCore`.
    let image: String
    /// Demangled function name, or nil when the binary is stripped. In a stripped (Release) build
    /// dladdr can only name the nearest exported symbol, so trust `imageOffset` over this there.
    let symbol: String?
    /// Bytes into `symbol`.
    let symbolOffset: UInt
    /// address − image load address: what `atos -l` / a dSYM needs when `symbol` is nil or approximate.
    let imageOffset: UInt
    /// True for frames in the app's own binary (which includes every SPM module it links).
    let isAppCode: Bool

    /// An app frame worth naming as a culprit — not the entry point every stack bottoms out in.
    var isInformativeAppFrame: Bool {
        guard isAppCode, let symbol else { return false }
        // `$main` (the @main type), `main`, and the entry Xcode adds to Debug builds.
        return !symbol.contains("$main") && symbol != "main" && !symbol.hasPrefix("main ")
            && !symbol.contains("main_executable_dylib_entry_point")
    }

    var line: String {
        let index = String(self.index).padding(toLength: 3, withPad: " ", startingAt: 0)
        let image = self.image.padding(toLength: max(self.image.count, 28), withPad: " ", startingAt: 0)
        let location = symbol.map { "\($0) + \(symbolOffset)" } ?? String(format: "0x%llx", UInt64(imageOffset))
        return "\(index) \(image) \(location)"
    }
}

enum MachStats {
    // MARK: - Memory

    /// What iOS counts against the app's memory limit (Xcode's memory gauge shows the same number).
    static func memoryFootprint() -> UInt64? {
        var info = task_vm_info_data_t()
        var count = mach_msg_type_number_t(MemoryLayout<task_vm_info_data_t>.size / MemoryLayout<integer_t>.size)
        let result = withUnsafeMutablePointer(to: &info) {
            $0.withMemoryRebound(to: integer_t.self, capacity: Int(count)) {
                task_info(mach_task_self_, task_flavor_t(TASK_VM_INFO), $0, &count)
            }
        }
        return result == KERN_SUCCESS ? info.phys_footprint : nil
    }

    /// How much more the app may allocate before iOS kills it. nil on the simulator, which has no limit.
    static func availableMemory() -> UInt64? {
        let available = os_proc_available_memory()
        return available > 0 ? UInt64(available) : nil
    }

    // MARK: - Threads

    /// The main thread's system-wide id. Recorded by BugeyeHub.install (main thread) at launch;
    /// never fetched with DispatchQueue.main.sync, which would deadlock the freeze watchdog during
    /// the very freeze it is trying to capture.
    private(set) static var mainThreadId: UInt64 = Thread.isMainThread ? currentThreadId : 0

    /// Call on the main thread.
    static func recordMainThread() {
        guard Thread.isMainThread else { return }
        mainThreadId = currentThreadId
    }

    static var currentThreadId: UInt64 {
        var id: UInt64 = 0
        pthread_threadid_np(nil, &id)
        return id
    }

    /// Every thread in the app with its CPU share, busiest first.
    static func threads() -> [ThreadInfo] {
        var list: thread_act_array_t?
        var count: mach_msg_type_number_t = 0
        guard task_threads(mach_task_self_, &list, &count) == KERN_SUCCESS, let list else { return [] }
        defer { release(list, count: count) }

        var result: [ThreadInfo] = []
        for index in 0..<Int(count) {
            let thread = list[index]
            guard let basic = basicInfo(of: thread) else { continue }
            let id = identifier(of: thread) ?? UInt64(thread)
            let idle = basic.flags & TH_FLAGS_IDLE != 0
            let cpu = idle ? 0 : Double(basic.cpu_usage) / Double(TH_USAGE_SCALE) * 100
            let isMain = id == mainThreadId
            let rawName = name(of: thread)
            let name = isMain ? "main" : (rawName.isEmpty ? "Thread \(index) (unnamed)" : rawName)
            result.append(ThreadInfo(id: id, name: name, cpuPercent: cpu,
                                             state: Self.state(basic.run_state), isMain: isMain))
        }
        return result.sorted { $0.cpuPercent > $1.cpuPercent }
    }

    /// Sum of every thread's share — what Xcode's CPU gauge shows.
    static func totalCPU(_ threads: [ThreadInfo]) -> Double {
        threads.reduce(0) { $0 + $1.cpuPercent }
    }

    static func isDebuggerAttached() -> Bool {
        var info = kinfo_proc()
        var size = MemoryLayout<kinfo_proc>.stride
        var mib: [Int32] = [CTL_KERN, KERN_PROC, KERN_PROC_PID, getpid()]
        guard sysctl(&mib, u_int(mib.count), &info, &size, nil, 0) == 0 else { return false }
        return info.kp_proc.p_flag & P_TRACED != 0
    }

    // MARK: - Backtraces

    static let maxFrames = 128
    /// One capture at a time: the address buffer is shared and must not be allocated on demand.
    private static let captureLock = NSLock()
    private static let addressBuffer = UnsafeMutablePointer<UInt>.allocate(capacity: maxFrames)

    /// The main thread's stack, symbolicated. Call from any thread except main.
    static func mainThreadBacktrace() -> [StackFrame] {
        backtrace(ofThreadWithId: mainThreadId)
    }

    /// Captures the stack of the thread with this id. Empty if it is the calling thread or gone.
    static func backtrace(ofThreadWithId id: UInt64) -> [StackFrame] {
        guard id != currentThreadId, let port = port(ofThreadWithId: id) else { return [] }
        defer { mach_port_deallocate(mach_task_self_, port) }
        return symbolicate(rawBacktrace(of: port))
    }

    /// Raw return addresses, newest first. The thread must not be the calling thread.
    static func rawBacktrace(of thread: thread_t) -> [UInt] {
        captureLock.lock()
        defer { captureLock.unlock() }
        let count = backtrace(of: thread, into: addressBuffer)
        // Allocation is fine again: the thread has been resumed.
        return Array(UnsafeBufferPointer(start: addressBuffer, count: count))
    }

    /// Suspends `thread`, walks its frame pointers into `buffer`, resumes it. Returns the frame count.
    /// NOTHING between suspend and resume may allocate or take a lock — see the file header.
    private static func backtrace(of thread: thread_t, into buffer: UnsafeMutablePointer<UInt>) -> Int {
        // Read before suspending: the first access to a static can take the runtime's once-lock.
        let limit = maxFrames
        guard thread_suspend(thread) == KERN_SUCCESS else { return 0 }
        defer { thread_resume(thread) }

        var programCounter: UInt = 0
        var linkRegister: UInt = 0
        var framePointer: UInt = 0
        guard registers(of: thread, programCounter: &programCounter, linkRegister: &linkRegister,
                        framePointer: &framePointer) else { return 0 }

        var count = 0
        buffer[count] = stripPointerAuthentication(programCounter)
        count += 1
        // Each frame record is { caller's frame pointer, return address }.
        var record: (UInt, UInt) = (0, 0)
        var firstReturn: UInt = 0
        while framePointer != 0, count < limit, readFrameRecord(at: framePointer, into: &record) {
            let returnAddress = stripPointerAuthentication(record.1)
            if returnAddress == 0 { break }
            if firstReturn == 0 { firstReturn = returnAddress }
            buffer[count] = returnAddress
            count += 1
            // Stacks grow down: a caller's frame is always higher. Anything else is a corrupt chain.
            if record.0 <= framePointer { break }
            framePointer = record.0
        }
        // A leaf function that has not pushed a frame yet only has its caller in the link register.
        let strippedLink = stripPointerAuthentication(linkRegister)
        if strippedLink != 0, strippedLink != firstReturn, strippedLink != buffer[0], count < limit {
            var index = count
            while index > 1 {
                buffer[index] = buffer[index - 1]
                index -= 1
            }
            buffer[1] = strippedLink
            count += 1
        }
        return count
    }

    private static func registers(of thread: thread_t, programCounter: inout UInt, linkRegister: inout UInt,
                                  framePointer: inout UInt) -> Bool {
        #if arch(arm64)
        var state = arm_thread_state64_t()
        var count = mach_msg_type_number_t(MemoryLayout<arm_thread_state64_t>.size / MemoryLayout<natural_t>.size)
        let result = withUnsafeMutablePointer(to: &state) {
            $0.withMemoryRebound(to: natural_t.self, capacity: Int(count)) {
                thread_get_state(thread, thread_state_flavor_t(ARM_THREAD_STATE64), $0, &count)
            }
        }
        guard result == KERN_SUCCESS else { return false }
        programCounter = UInt(state.__pc)
        linkRegister = UInt(state.__lr)
        framePointer = UInt(state.__fp)
        return true
        #elseif arch(x86_64)
        var state = x86_thread_state64_t()
        var count = mach_msg_type_number_t(MemoryLayout<x86_thread_state64_t>.size / MemoryLayout<natural_t>.size)
        let result = withUnsafeMutablePointer(to: &state) {
            $0.withMemoryRebound(to: natural_t.self, capacity: Int(count)) {
                thread_get_state(thread, thread_state_flavor_t(x86_THREAD_STATE64), $0, &count)
            }
        }
        guard result == KERN_SUCCESS else { return false }
        programCounter = UInt(state.__rip)
        linkRegister = 0
        framePointer = UInt(state.__rbp)
        return true
        #else
        return false
        #endif
    }

    /// Reads 16 bytes at `address` without trusting it: a bad pointer returns false, not a crash.
    private static func readFrameRecord(at address: UInt, into record: inout (UInt, UInt)) -> Bool {
        var copied: vm_size_t = 0
        let size = vm_size_t(MemoryLayout<(UInt, UInt)>.size)
        let result = withUnsafeMutablePointer(to: &record) {
            vm_read_overwrite(mach_task_self_, vm_address_t(address), size,
                              vm_address_t(UInt(bitPattern: $0)), &copied)
        }
        return result == KERN_SUCCESS && copied == size
    }

    /// arm64e signs return addresses; the top bits are a signature, not part of the address.
    private static func stripPointerAuthentication(_ address: UInt) -> UInt {
        #if arch(arm64)
        return address & 0x0000_000F_FFFF_FFFF
        #else
        return address
        #endif
    }

    // MARK: - Mach helpers

    /// A send right to the thread's port; the caller deallocates it (`releasePort`).
    static func port(ofThreadWithId id: UInt64) -> thread_t? {
        var list: thread_act_array_t?
        var count: mach_msg_type_number_t = 0
        guard task_threads(mach_task_self_, &list, &count) == KERN_SUCCESS, let list else { return nil }
        var found: thread_t?
        for index in 0..<Int(count) {
            let thread = list[index]
            if found == nil, identifier(of: thread) == id {
                found = thread          // keep this right; the caller releases it
            } else {
                mach_port_deallocate(mach_task_self_, thread)
            }
        }
        vm_deallocate(mach_task_self_, vm_address_t(UInt(bitPattern: list)),
                      vm_size_t(Int(count) * MemoryLayout<thread_t>.stride))
        return found
    }

    static func releasePort(_ port: thread_t) {
        mach_port_deallocate(mach_task_self_, port)
    }

    private static func release(_ list: thread_act_array_t, count: mach_msg_type_number_t) {
        for index in 0..<Int(count) {
            mach_port_deallocate(mach_task_self_, list[index])
        }
        vm_deallocate(mach_task_self_, vm_address_t(UInt(bitPattern: list)),
                      vm_size_t(Int(count) * MemoryLayout<thread_t>.stride))
    }

    private static func basicInfo(of thread: thread_t) -> thread_basic_info? {
        var info = thread_basic_info()
        var count = mach_msg_type_number_t(MemoryLayout<thread_basic_info>.size / MemoryLayout<natural_t>.size)
        let result = withUnsafeMutablePointer(to: &info) {
            $0.withMemoryRebound(to: integer_t.self, capacity: Int(count)) {
                thread_info(thread, thread_flavor_t(THREAD_BASIC_INFO), $0, &count)
            }
        }
        return result == KERN_SUCCESS ? info : nil
    }

    private static func identifier(of thread: thread_t) -> UInt64? {
        var info = thread_identifier_info()
        var count = mach_msg_type_number_t(MemoryLayout<thread_identifier_info>.size / MemoryLayout<natural_t>.size)
        let result = withUnsafeMutablePointer(to: &info) {
            $0.withMemoryRebound(to: integer_t.self, capacity: Int(count)) {
                thread_info(thread, thread_flavor_t(THREAD_IDENTIFIER_INFO), $0, &count)
            }
        }
        return result == KERN_SUCCESS ? info.thread_id : nil
    }

    private static func name(of thread: thread_t) -> String {
        var info = thread_extended_info()
        var count = mach_msg_type_number_t(MemoryLayout<thread_extended_info>.size / MemoryLayout<natural_t>.size)
        let result = withUnsafeMutablePointer(to: &info) {
            $0.withMemoryRebound(to: integer_t.self, capacity: Int(count)) {
                thread_info(thread, thread_flavor_t(THREAD_EXTENDED_INFO), $0, &count)
            }
        }
        guard result == KERN_SUCCESS else { return "" }
        return withUnsafeBytes(of: info.pth_name) { bytes in
            String(bytes: bytes.prefix { $0 != 0 }, encoding: .utf8) ?? ""
        }
    }

    private static func state(_ runState: Int32) -> String {
        switch runState {
        case TH_STATE_RUNNING: return "running"
        case TH_STATE_STOPPED: return "stopped"
        case TH_STATE_WAITING: return "waiting"
        case TH_STATE_UNINTERRUPTIBLE: return "blocked"
        case TH_STATE_HALTED: return "halted"
        default: return "?"
        }
    }
}
