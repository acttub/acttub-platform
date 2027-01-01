package com.acttub.actingapi.coaching.analysis;

import com.acttub.actingapi.platform.observability.ExternalFailure;

public class ObjectETagMismatchError extends RuntimeException implements ExternalFailure {
    public ObjectETagMismatchError(String message) {
        super(message);
    }
}
