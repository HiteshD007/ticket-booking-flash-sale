import { describe, expect, it } from "vitest";
import type { Booking, BookingStatus, Payment } from "./api/types";
import { paymentState } from "./payment-state";

const state = (status: BookingStatus, payments: Payment["status"][], returned = false) =>
  paymentState({ status } as Booking, payments.map((s, i) => ({ id: String(i), status: s, amount: 1, createdAt: "" })), returned);

describe("paymentState", () => {
  it("asks nothing of someone who hasn't paid yet", () => {
    expect(state("PENDING_PAYMENT", [])).toEqual({ progress: "none", refund: "none", unsettled: false });
    expect(state("PENDING_PAYMENT", ["CREATED"]).progress).toBe("none");
  });
  it("checks after the pay page, and confirms once the money is there", () => {
    expect(state("PENDING_PAYMENT", ["CREATED"], true)).toMatchObject({ progress: "checking", unsettled: true });
    expect(state("PENDING_PAYMENT", ["CAPTURED"])).toMatchObject({ progress: "confirming", unsettled: true });
    expect(state("CONFIRMED", ["CAPTURED"], true)).toEqual({ progress: "none", refund: "none", unsettled: false });
  });
  it("shows a decline only until the next try", () => {
    expect(state("PENDING_PAYMENT", ["FAILED"], true)).toMatchObject({ progress: "declined", unsettled: false });
    expect(state("PENDING_PAYMENT", ["CREATED", "FAILED"], true).progress).toBe("checking");
  });
  it("announces refunds, also for a second payment of a confirmed booking", () => {
    expect(state("EXPIRED", ["CAPTURED"])).toMatchObject({ refund: "pending", unsettled: true });
    expect(state("EXPIRED", ["REFUND_PENDING"])).toMatchObject({ refund: "pending", unsettled: true });
    expect(state("EXPIRED", ["REFUNDED"])).toMatchObject({ refund: "done", unsettled: false });
    expect(state("CONFIRMED", ["REFUND_PENDING", "CAPTURED"]).refund).toBe("pending");
  });
});
