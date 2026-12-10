package br.com.sysfati.security;

import jakarta.validation.Validator;
import jakarta.validation.constraints.Email;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.DelegatingPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.crypto.password.Pbkdf2PasswordEncoder;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Codificação e verificação de senhas.
 *
 * <p>{@code sysfati-pbkdf2-v1} é só o identificador do formato no {@link DelegatingPasswordEncoder}; não entra na
 * derivação (PBKDF2-HMAC-SHA256, segredo vazio, salt de 16 bytes e 600 000 iterações gravados no próprio hash).
 * Registros com o identificador anterior são convertidos pela migration V20 antes de a aplicação aceitar conexões,
 * por isso o código não precisa reconhecê-lo. Hashes bcrypt legados continuam aceitos.
 * Não altere algoritmo, formato ou custo como parte de limpeza; uma migração de hash exige plano próprio.
 */
@Component
class Credenciais {

    private static final String FORMATO = "sysfati-pbkdf2-v1";
    private static final Pattern HASH_ATUAL = Pattern.compile("\\{" + FORMATO + "}[0-9a-f]{96}");
    // Custo máximo 14 e bits de preenchimento canônicos do salt e do hash bcrypt.
    private static final Pattern BCRYPT = Pattern.compile(
            "\\$2[aby]\\$(?:0[4-9]|1[0-4])\\$[./A-Za-z0-9]{21}[.Oeu][./A-Za-z0-9]{30}[.CGKOSWaeimquy26]");
    private static final String PREFIXO_BCRYPT = "{bcrypt}";
    private final Validator validator;

    Credenciais(Validator validator) {
        this.validator = validator;
    }

    String normalizarEmail(String informado) {
        String email = informado == null ? "" : informado.strip().toLowerCase(Locale.ROOT);
        int arroba = email.lastIndexOf('@');
        if (email.length() > 254 || arroba < 1 || arroba > 64
                || !email.chars().allMatch(c -> c >= 33 && c <= 126)
                || !validator.validate(new Endereco(email)).isEmpty()) {
            throw new DadosInvalidos("Informe um e-mail válido de até 254 caracteres.");
        }
        return email;
    }

    static boolean senhaUtilizavel(String senha) {
        return senha != null && !senha.isEmpty() && senha.length() <= 256
                && senha.codePointCount(0, senha.length()) <= 128
                && senha.codePoints().noneMatch(c -> c == 0
                        || (c >= Character.MIN_SURROGATE && c <= Character.MAX_SURROGATE));
    }

    static void validarSenhaNova(String senha) {
        if (!senhaUtilizavel(senha) || senha.codePointCount(0, senha.length()) < 15) {
            throw new DadosInvalidos("Informe uma senha válida de 15 a 128 caracteres.");
        }
    }

    static boolean formatoSuportado(String hash) {
        return HASH_ATUAL.matcher(hash).matches() || BCRYPT.matcher(semPrefixoBcrypt(hash)).matches();
    }

    static PasswordEncoder encoder() {
        var pbkdf2 = new Pbkdf2PasswordEncoder("", 16, 600_000,
                Pbkdf2PasswordEncoder.SecretKeyFactoryAlgorithm.PBKDF2WithHmacSHA256);
        var bcrypt = new PasswordEncoder() {
            private final BCryptPasswordEncoder delegado = new BCryptPasswordEncoder();

            @Override
            public String encode(CharSequence senha) {
                return delegado.encode(senha);
            }

            @Override
            public boolean matches(CharSequence senha, String hash) {
                return senha != null && senha.toString().getBytes(StandardCharsets.UTF_8).length <= 72
                        && BCRYPT.matcher(hash).matches() && delegado.matches(senha, hash);
            }
        };
        var encoder = new DelegatingPasswordEncoder(FORMATO, Map.of(FORMATO, pbkdf2, "bcrypt", bcrypt));
        encoder.setDefaultPasswordEncoderForMatches(bcrypt);
        return encoder;
    }

    private static String semPrefixoBcrypt(String hash) {
        return hash.startsWith(PREFIXO_BCRYPT) ? hash.substring(PREFIXO_BCRYPT.length()) : hash;
    }

    private record Endereco(@Email String email) {}

    static final class DadosInvalidos extends IllegalArgumentException {
        DadosInvalidos(String mensagem) {
            super(mensagem);
        }
    }
}
