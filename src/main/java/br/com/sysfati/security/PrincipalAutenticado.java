package br.com.sysfati.security;

import br.com.sysfati.domain.contabil.entity.Usuario;
import org.springframework.security.core.CredentialsContainer;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.userdetails.UserDetails;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Collection;
import java.util.HexFormat;
import java.util.List;

final class PrincipalAutenticado implements UserDetails, CredentialsContainer {

    private final IdentidadeAutenticada.Usuario identidade;
    private final String versaoCredencial;
    private transient String senhaHash;

    PrincipalAutenticado(Usuario usuario) {
        identidade = new IdentidadeAutenticada.Usuario(usuario.getId(), usuario.getNome(), usuario.getEmail());
        senhaHash = usuario.getSenhaHash();
        versaoCredencial = calcularVersao(senhaHash);
    }

    IdentidadeAutenticada.Usuario identidade() {
        return identidade;
    }

    boolean corresponde(Usuario usuario) {
        return usuario.isAtivo() && versaoCredencial.equals(calcularVersao(usuario.getSenhaHash()));
    }

    @Override
    public String getUsername() {
        return identidade.email();
    }

    @Override
    public String getPassword() {
        return senhaHash;
    }

    @Override
    public Collection<? extends GrantedAuthority> getAuthorities() {
        return List.of();
    }

    @Override
    public void eraseCredentials() {
        senhaHash = null;
    }

    private static String calcularVersao(String hash) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(hash.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 indisponível.", e);
        }
    }
}
