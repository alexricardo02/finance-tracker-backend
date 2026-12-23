package com.example.events;

/** Published in the transaction that saves an outbox row, so the row can be relayed as soon as it commits. */
public record OutboxEventSaved() {}
