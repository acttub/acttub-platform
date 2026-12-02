package com.acttub.actingapi.coaching.coach.app;

enum DirectVideoRoute {
    INTENTION("intention"), CORRECTION("correction"),
    UNSURE("unsure"), METHOD("method"), ACKNOWLEDGEMENT("acknowledgement"),
    CLOSING("closing"), OTHER("other"), GENERAL("general");

    final String id;
    DirectVideoRoute(String id) { this.id = id; }
}
