package br.com.discstrike.match.infrastructure;

import java.math.BigDecimal;
import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.ValueDeserializer;

/** Fields that accept only JSON numbers. By default Jackson also reads "125" and cuts 0.5 down to 0. */
final class StrictNumbers {

    private StrictNumbers() {}

    static final class Decimal extends ValueDeserializer<BigDecimal> {

        @Override
        public BigDecimal deserialize(JsonParser parser, DeserializationContext context) {
            return parser.currentToken().isNumeric()
                    ? parser.getDecimalValue()
                    : (BigDecimal) context.handleUnexpectedToken(BigDecimal.class, parser);
        }
    }

    static final class Whole extends ValueDeserializer<Long> {

        @Override
        public Long deserialize(JsonParser parser, DeserializationContext context) {
            return parser.currentToken() == JsonToken.VALUE_NUMBER_INT
                    ? (Long) parser.getLongValue()
                    : (Long) context.handleUnexpectedToken(Long.class, parser);
        }
    }
}
