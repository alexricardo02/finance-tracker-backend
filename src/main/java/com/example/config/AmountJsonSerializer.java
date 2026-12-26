package com.example.config;

import com.example.service.Money;
import org.springframework.boot.jackson.JacksonComponent;
import tools.jackson.core.JsonGenerator;
import tools.jackson.databind.SerializationContext;
import tools.jackson.databind.ValueSerializer;

import java.math.BigDecimal;

// numeric(24,4) columns come back as 100.0000. Clients keep receiving the JSON number 100.0.
@JacksonComponent
public class AmountJsonSerializer extends ValueSerializer<BigDecimal> {

    @Override
    public void serialize(BigDecimal value, JsonGenerator generator, SerializationContext context) {
        generator.writeNumber(Money.withoutPadding(value));
    }
}
