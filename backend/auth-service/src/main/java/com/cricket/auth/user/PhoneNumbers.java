package com.cricket.auth.user;

import com.cricket.auth.error.ApiException;
import org.springframework.http.HttpStatus;

/** One spelling per phone (E.164). Otherwise "98765 43210" and "+91 9876543210" become two accounts (D-002). */
public final class PhoneNumbers {

    private PhoneNumbers() { }

    public static String normalize(String input) {
        String phone = input.replaceAll("[\\s()-]", "");
        if (phone.matches("0?[6-9][0-9]{9}")) phone = "+91" + phone.substring(phone.length() - 10);   // Indian mobile without country code
        if (!phone.matches("\\+[1-9][0-9]{6,14}")) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_PHONE", "Enter a valid phone number, e.g. +91 98765 43210");
        }
        return phone;
    }
}
