package com.cricket.auth.otp;

/** Swap in an SMS provider here (D-031). */
public interface OtpSender {
    void send(String phone, String code);
}
