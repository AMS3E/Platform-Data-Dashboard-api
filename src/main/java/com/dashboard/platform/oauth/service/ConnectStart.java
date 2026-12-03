package com.dashboard.platform.oauth.service;

import com.dashboard.platform.oauth.dto.response.ConnectResponse;

/** Result of starting an authorization: the response body plus the raw browser-binding value for the cookie. */
public record ConnectStart(ConnectResponse response, String bindingValue) {

    @Override
    public String toString() {
        return "ConnectStart[response=" + response + ", bindingValue=***]";
    }
}
