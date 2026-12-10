package br.com.sysfati.api;

import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.converter.HttpMessageConverters;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
import tools.jackson.core.JsonGenerator;
import tools.jackson.databind.cfg.EnumFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JavaType;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.module.SimpleModule;
import tools.jackson.databind.ObjectReader;
import tools.jackson.databind.SerializationContext;
import tools.jackson.databind.ValueSerializer;

import java.math.BigDecimal;

@Configuration(proxyBeanMethods = false)
@RequiredArgsConstructor
class JsonContabil implements WebMvcConfigurer {

    private final JsonMapper json;

    @Override
    public void configureMessageConverters(HttpMessageConverters.ServerBuilder conversores) {
        var modulo = new SimpleModule();
        modulo.addSerializer(BigDecimal.class, new ValueSerializer<BigDecimal>() {
            @Override
            public void serialize(BigDecimal valor, JsonGenerator gerador, SerializationContext contexto) {
                gerador.writeString(valor.toPlainString());
            }
        });
        var mapperHttp = json.rebuild().addModule(modulo).build();
        conversores.withJsonConverter(new JacksonJsonHttpMessageConverter(mapperHttp) {
            @Override
            protected ObjectReader customizeReader(ObjectReader leitor, JavaType tipo) {
                if (EntradaApi.class.isAssignableFrom(tipo.getRawClass())) {
                    return leitor.with(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                            .with(EnumFeature.FAIL_ON_NUMBERS_FOR_ENUMS)
                            .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                            .without(DeserializationFeature.ACCEPT_FLOAT_AS_INT);
                }
                return leitor;
            }
        });
    }
}
