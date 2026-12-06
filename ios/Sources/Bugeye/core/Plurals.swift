/// "1 call", "2 calls". Pass `many` for irregular plurals such as "address" and "addresses".
func counted(_ count: Int, _ noun: String, many: String? = nil) -> String {
    "\(count) \(count == 1 ? noun : (many ?? noun + "s"))"
}
