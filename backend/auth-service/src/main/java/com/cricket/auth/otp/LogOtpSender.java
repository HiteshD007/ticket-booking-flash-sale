package com.cricket.auth.otp;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/** DEV: prints the code instead of sending an SMS (D-031). Never log OTPs in production. */
@Component
class LogOtpSender implements OtpSender {

    private static final Logger log = LoggerFactory.getLogger(LogOtpSender.class);

    @Override
    public void send(String phone, String code) { log.info("OTP for {}: {}", phone, code); }
}
