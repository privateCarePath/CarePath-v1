package com.carepath.web.dto;

/** What the sign-in page can offer: {@code passwordReset} is false while the server can't send email. */
public record AuthOptionsResponse(boolean passwordReset) {
}
