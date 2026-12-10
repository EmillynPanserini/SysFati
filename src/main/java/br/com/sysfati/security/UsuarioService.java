package br.com.sysfati.security;

import br.com.sysfati.domain.contabil.entity.Usuario;
import br.com.sysfati.domain.contabil.repository.UsuarioRepository;
import br.com.sysfati.security.AuditoriaAutenticacao.Acao;
import br.com.sysfati.security.Credenciais.DadosInvalidos;
import com.fasterxml.jackson.annotation.JsonProperty;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

@Service
public class UsuarioService {

    public record Cadastro(String nome, String email,
                           @JsonProperty(access = JsonProperty.Access.WRITE_ONLY) String senha) {
        @Override
        public String toString() {
            return "Cadastro";
        }
    }

    private final UsuarioRepository usuarios;
    private final Credenciais credenciais;
    private final PasswordEncoder encoder;
    private final AuditoriaAutenticacao auditoria;

    UsuarioService(UsuarioRepository usuarios, Credenciais credenciais, PasswordEncoder encoder,
                   AuditoriaAutenticacao auditoria) {
        this.usuarios = usuarios;
        this.credenciais = credenciais;
        this.encoder = encoder;
        this.auditoria = auditoria;
    }

    @Transactional
    public IdentidadeAutenticada.Usuario cadastrar(Cadastro dados) {
        if (dados == null || dados.nome() == null) {
            throw new DadosInvalidos("Informe o nome do usuário.");
        }
        String nome = dados.nome().strip();
        if (nome.isEmpty() || nome.indexOf(0) >= 0 || nome.codePointCount(0, nome.length()) > 150) {
            throw new DadosInvalidos("Informe um nome válido de até 150 caracteres.");
        }
        String email = credenciais.normalizarEmail(dados.email());
        Credenciais.validarSenhaNova(dados.senha());

        UUID id = UUID.randomUUID();
        if (usuarios.cadastrar(id, nome, email, encoder.encode(dados.senha())) == 0) {
            throw new CadastroIndisponivel();
        }
        auditoria.registrar(Acao.CADASTRAR_USUARIO, id);
        return new IdentidadeAutenticada.Usuario(id, nome, email);
    }

    @Transactional
    public void alterarSenha(String atual, String nova) {
        PrincipalAutenticado principal = IdentidadeAutenticada.principal();
        Credenciais.validarSenhaNova(nova);
        UUID id = principal.identidade().usuarioId();
        Usuario usuario = usuarios.bloquearPorId(id).filter(principal::corresponde)
                .orElseThrow(UsuarioService::credenciaisInvalidas);
        if (!Credenciais.senhaUtilizavel(atual) || !encoder.matches(atual, usuario.getSenhaHash())) {
            throw credenciaisInvalidas();
        }
        usuario.substituirSenhaHash(encoder.encode(nova));
        auditoria.registrar(Acao.ALTERAR_SENHA, id);
    }

    static BadCredentialsException credenciaisInvalidas() {
        return new BadCredentialsException("Credenciais inválidas.");
    }

    static final class CadastroIndisponivel extends RuntimeException {}
}
