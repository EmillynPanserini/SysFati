package br.com.sysfati.demo;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.EnableScheduling;

/** Ativa os recursos de demonstração. Sem o perfil {@code demo}, nada deste pacote é carregado. */
@Configuration(proxyBeanMethods = false)
@Profile("demo")
@EnableScheduling
@EnableConfigurationProperties(ConfiguracaoDemonstracao.class)
public class ModuloDemonstracao {
}
