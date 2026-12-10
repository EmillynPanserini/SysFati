package br.com.sysfati.security;

import org.springframework.security.authentication.AuthenticationCredentialsNotFoundException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

import java.io.Serializable;
import java.util.UUID;

public final class IdentidadeAutenticada {

    private IdentidadeAutenticada() {}

    public record Usuario(UUID usuarioId, String nome, String email) implements Serializable {}

    public static Usuario atual() {
        return principal().identidade();
    }

    static PrincipalAutenticado principal() {
        PrincipalAutenticado usuario = extrair(SecurityContextHolder.getContext().getAuthentication());
        if (usuario == null) {
            throw new AuthenticationCredentialsNotFoundException("Autenticação necessária.");
        }
        return usuario;
    }

    static PrincipalAutenticado extrair(Authentication autenticacao) {
        if (autenticacao != null && autenticacao.isAuthenticated()
                && autenticacao.getPrincipal() instanceof PrincipalAutenticado usuario) {
            return usuario;
        }
        return null;
    }
}
