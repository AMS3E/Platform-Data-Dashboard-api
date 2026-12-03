package com.dashboard.platform.integration.facebook.service;

import com.dashboard.platform.integration.facebook.dto.response.DataDeletionCallbackResponse;
import com.dashboard.platform.integration.facebook.dto.response.DataDeletionStatusResponse;

/**
 * Meta app callbacks: "Deauthorize callback URL" and "Data deletion request callback URL". Both carry a
 * {@code signed_request} signed with the app secret; unsigned or tampered requests are rejected.
 */
public interface MetaCallbackService {

    /** The person removed the app: disconnect every connection of that Facebook user (credentials deleted). */
    void deauthorize(String signedRequest);

    /** The person asked Meta to delete their data: disconnect and delete all data collected for them. */
    DataDeletionCallbackResponse requestDeletion(String signedRequest);

    /** Public status lookup for the confirmation code returned to Meta. */
    DataDeletionStatusResponse deletionStatus(String confirmationCode);
}
