package com.acttub.actingapi.coaching.coach.app;

import tools.jackson.databind.node.ObjectNode;

public record CoachReply(String message, String status, ObjectNode handoff) {
}
