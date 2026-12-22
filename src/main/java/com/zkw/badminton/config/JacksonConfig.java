package com.zkw.badminton.config;

import com.fasterxml.jackson.core.JsonGenerator;
import com.fasterxml.jackson.databind.SerializerProvider;
import com.fasterxml.jackson.databind.ser.std.StdSerializer;
import org.springframework.boot.autoconfigure.jackson.Jackson2ObjectMapperBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.io.IOException;

/**
 * 雪花订单 ID（19 位）超过 JS Number 安全整数范围（2^53-1），浏览器 JSON.parse 会丢精度。
 * 仅当 Long 超出安全范围时序列化为字符串，普通 ID 仍保持数字，对既有 API 调用方（Python/PowerShell）无影响。
 */
@Configuration
public class JacksonConfig {

    private static final long JS_MAX_SAFE_INTEGER = 9_007_199_254_740_991L;

    @Bean
    public Jackson2ObjectMapperBuilderCustomizer safeLongCustomizer() {
        return builder -> {
            SafeLongSerializer serializer = new SafeLongSerializer();
            builder.serializerByType(Long.class, serializer);
            builder.serializerByType(Long.TYPE, serializer);
        };
    }

    static class SafeLongSerializer extends StdSerializer<Long> {
        SafeLongSerializer() {
            super(Long.class);
        }

        @Override
        public void serialize(Long value, JsonGenerator gen, SerializerProvider provider) throws IOException {
            if (Math.abs(value) > JS_MAX_SAFE_INTEGER) {
                gen.writeString(value.toString());
            } else {
                gen.writeNumber(value);
            }
        }
    }
}
