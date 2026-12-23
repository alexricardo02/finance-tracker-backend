package com.example.events;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;

public class PrimaryCurrencyChangedEvent {

    private final Integer userId;
    private final String username;
    private final String newCurrency;

    @JsonCreator
    public PrimaryCurrencyChangedEvent(@JsonProperty("userId") Integer userId,
                                       @JsonProperty("username") String username,
                                       @JsonProperty("newCurrency") String newCurrency) {
        this.userId = userId;
        this.username = username;
        this.newCurrency = newCurrency;
    }

    public Integer getUserId() { return userId; }
    public String getUsername() { return username; }
    public String getNewCurrency() { return newCurrency; }
}