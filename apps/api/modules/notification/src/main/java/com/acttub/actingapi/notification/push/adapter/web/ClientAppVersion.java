package com.acttub.actingapi.notification.push.adapter.web;

import com.acttub.actingapi.platform.text.DottedVersion;

final class ClientAppVersion {
    private ClientAppVersion() {}

    static String parse(String client) {
        if (client == null || !client.startsWith("app/") || client.length() == 4) return null;
        String version = client.substring(4);
        return DottedVersion.valid(version) ? version : null;
    }
}
