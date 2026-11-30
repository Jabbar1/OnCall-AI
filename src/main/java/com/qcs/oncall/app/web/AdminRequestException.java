package com.qcs.oncall.app.web;

final class AdminRequestException extends RuntimeException {
    final int status;
    final String code;

    AdminRequestException(int status, String code) {
        super(code);
        this.status = status;
        this.code = code;
    }

    static AdminRequestException missing() {
        return new AdminRequestException(404, "NOT_FOUND");
    }
}
