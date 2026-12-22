package com.example.config;

import com.example.service.Money;
import com.fasterxml.jackson.core.JsonGenerator;
import com.fasterxml.jackson.databind.JsonSerializer;
import com.fasterxml.jackson.databind.SerializerProvider;
import org.springframework.boot.jackson.JsonComponent;

import java.io.IOException;
import java.math.BigDecimal;

// numeric(24,4) columns come back as 100.0000. Clients keep receiving the JSON number 100.0.
@JsonComponent
public class AmountJsonSerializer extends JsonSerializer<BigDecimal> {

    @Override
    public void serialize(BigDecimal value, JsonGenerator generator, SerializerProvider serializers) throws IOException {
        generator.writeNumber(Money.withoutPadding(value));
    }
}
