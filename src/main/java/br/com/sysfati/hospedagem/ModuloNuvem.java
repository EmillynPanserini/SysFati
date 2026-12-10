package br.com.sysfati.hospedagem;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;

/**
 * Ativa a versão completa hospedada (perfil {@code cloud}). Não carrega nada da demonstração: sem contas
 * temporárias, dados fictícios ou limpeza agendada. Os dois perfis juntos são recusados na inicialização.
 */
@Configuration(proxyBeanMethods = false)
@Profile("cloud")
@EnableConfigurationProperties(ConfiguracaoNuvem.class)
public class ModuloNuvem {

    public ModuloNuvem(Environment ambiente) {
        if (ambiente.acceptsProfiles(Profiles.of("demo"))) {
            throw new IllegalStateException("Os perfis cloud e demo não podem ser ativados juntos.");
        }
    }
}
