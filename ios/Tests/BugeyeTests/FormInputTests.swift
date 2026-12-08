import XCTest

@testable import Bugeye

final class FormInputTests: XCTestCase {
    private let kolkata = TimeZone(identifier: "Asia/Kolkata")!
    private let newYork = TimeZone(identifier: "America/New_York")!
    /// 2026-12-10 13:00:00 UTC.
    private let moment = Date(timeIntervalSince1970: 1_796_907_600)

    private let fields: [FormField] = [
        .text("order-id", label: "Order ID", required: true),
        .number("fee", label: "Fee"),
        .choice("slot", label: "Slot", options: ["Morning", "Evening"]),
        .toggle("notify", label: "Notify", default: true),
        .date("day", label: "Day"),
        .dateTime("start", label: "Start", required: true)
    ]

    func testSmartPunctuationBecomesPlain() {
        XCTAssertEqual(FormModel.plainPunctuation("{\u{201C}a\u{201D}: \u{2018}b\u{2019}}"), #"{"a": 'b'}"#)
    }

    func testDefaultsAreText() {
        XCTAssertEqual(
            FormInput.defaults(fields),
            ["order-id": "", "fee": "", "slot": "Morning", "notify": "true", "day": "", "start": ""])
        XCTAssertEqual(FormField.number("n", label: "N", default: -12).defaultValue, "-12")
        XCTAssertEqual(FormField.number("n", label: "N", default: 3.5).defaultValue, "3.5")
        XCTAssertEqual(FormField.choice("c", label: "C", options: ["A", "B"], default: "B").defaultValue, "B")
        XCTAssertEqual(FormField.choice("c", label: "C", options: ["A", "B"], default: "Z").defaultValue, "A")
        XCTAssertEqual(FormField.toggle("t", label: "T").defaultValue, "false")
    }

    func testDateTimeCarriesTheDeviceOffset() {
        XCTAssertEqual(FormInput.dateTimeText(moment, timeZone: kolkata), "2026-12-10T18:30:00+05:30")
        XCTAssertEqual(FormInput.dateTimeText(moment, timeZone: newYork), "2026-12-10T08:00:00-05:00")
        XCTAssertEqual(
            FormInput.dateTimeText(moment, timeZone: TimeZone(identifier: "UTC")!), "2026-12-10T13:00:00+00:00")
        // Summer time moves the offset with the date.
        let june = Date(timeIntervalSince1970: 1_781_096_400)
        XCTAssertEqual(FormInput.dateTimeText(june, timeZone: newYork), "2026-06-10T09:00:00-04:00")
    }

    func testDateIsTheLocalDay() {
        let lateEvening = Date(timeIntervalSince1970: 1_796_944_500)  // 2026-12-10 23:15 UTC
        XCTAssertEqual(FormInput.dateText(lateEvening, timeZone: kolkata), "2026-12-11")
        XCTAssertEqual(FormInput.dateText(lateEvening, timeZone: newYork), "2026-12-10")
        XCTAssertNotNil(FormInput.date(fromDateText: "2026-02-28", timeZone: kolkata))
        XCTAssertNil(FormInput.date(fromDateText: "2026-2-28", timeZone: kolkata))
        XCTAssertNil(FormInput.date(fromDateText: "2026-02-30", timeZone: kolkata))
        XCTAssertNil(FormInput.date(fromDateText: "28/02/2026", timeZone: kolkata))
    }

    func testNumbersAreDecimals() {
        for text in ["0", "-12", "3.5", "007", "-0.25"] { XCTAssertTrue(FormInput.isNumber(text), text) }
        for text in ["", "-", "3.", ".5", "1e5", "+3", "3,5", "1 000", "NaN", "--1", "1.2.3"] {
            XCTAssertFalse(FormInput.isNumber(text), text)
        }
    }

    func testRequiredFieldsAndNumbersAreChecked() {
        var values = FormInput.defaults(fields)
        XCTAssertEqual(FormInput.problems(values, fields: fields), ["order-id": "Required", "start": "Required"])
        values["order-id"] = "   "
        values["start"] = "2026-12-10T18:30:00+05:30"
        values["fee"] = "12,5"
        XCTAssertEqual(
            FormInput.problems(values, fields: fields),
            ["order-id": "Required", "fee": "Enter a number, such as -12 or 3.5"])
        values["order-id"] = "42"
        values["fee"] = " 12.5 "
        XCTAssertEqual(FormInput.problems(values, fields: fields), [:])
    }

    func testSubmitGetsEveryKeyAsText() {
        var values = FormInput.defaults(fields)
        values["order-id"] = " 42 "
        values["fee"] = " 3.5 "
        XCTAssertEqual(
            FormInput.submitted(values, fields: fields),
            ["order-id": " 42 ", "fee": "3.5", "slot": "Morning", "notify": "true", "day": "", "start": ""])
    }

    func testPrefillOverridesDefaultsAndDropsWhatAFieldCannotHold() {
        let prefill = [
            "order-id": "42", "slot": "Night", "notify": "false", "day": "2026-12-11",
            "start": "2026-12-10T13:00:00Z", "unknown": "x"
        ]
        let values = FormInput.prefilled(
            FormInput.defaults(fields), with: prefill, fields: fields, timeZone: kolkata)
        XCTAssertEqual(
            values,
            [
                "order-id": "42", "fee": "", "slot": "Morning", "notify": "false", "day": "2026-12-11",
                "start": "2026-12-10T18:30:00+05:30"
            ])
        let rejected = FormInput.prefilled(
            FormInput.defaults(fields), with: ["notify": "yes", "day": "tomorrow", "start": "soon"], fields: fields,
            timeZone: kolkata)
        XCTAssertEqual(rejected, FormInput.defaults(fields))
    }
}
