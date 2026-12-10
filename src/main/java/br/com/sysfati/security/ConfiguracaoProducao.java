package br.com.sysfati.security;

import org.springframework.beans.factory.config.BeanFactoryPostProcessor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.util.StringUtils;

@Configuration(proxyBeanMethods = false)
@Profile("prod")
class ConfiguracaoProducao {

    @Bean
    static BeanFactoryPostProcessor exigirConfiguracaoDoBanco(Environment ambiente) {
        return fabrica -> {
            for (String chave : new String[]{"DB_URL", "DB_USERNAME", "DB_PASSWORD"}) {
                if (!StringUtils.hasText(ambiente.getProperty(chave))) {
                    throw new IllegalStateException("Configuracao obrigatoria em prod: " + chave);
                }
            }
        };
    }
}
