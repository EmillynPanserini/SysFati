package br.com.sysfati.application.contabil.service;

import br.com.sysfati.application.contabil.dto.LancamentoConsultado.Resumo;
import br.com.sysfati.domain.contabil.ErroContabil.*;
import br.com.sysfati.domain.contabil.enums.TipoPartida;
import br.com.sysfati.domain.contabil.repository.ExercicioContabilRepository;
import br.com.sysfati.domain.contabil.repository.PeriodoContabilRepository;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDate;
import java.util.*;

/**
 * Confirmação atômica e idempotente de um lançamento (simples ou composto) a partir do modal global.
 *
 * <p>Em uma única transação: resolve exercício e competência <b>pela data</b>, aplica a continuidade de exercício
 * vazio, cria o rascunho, adiciona as partidas e confirma. Se qualquer passo falhar, nada é gravado — não existe
 * lançamento parcial nem número consumido.
 *
 * <p><b>Idempotência.</b> O cliente envia um identificador de operação. Reenvios (timeout, resposta perdida,
 * duplo clique) serializam por {@code pg_advisory_xact_lock} sobre empresa+operação e retornam o lançamento já
 * confirmado quando o conteúdo (SHA-256) é o mesmo; conteúdo diferente com o mesmo identificador é conflito.
 * {@link #consultar} permite ao cliente descobrir o resultado de uma operação incerta sem reenviar. O registro
 * em {@code operacao_lancamento} é gravado na mesma transação do lançamento.
 */
@Service
@RequiredArgsConstructor
public class ConfirmacaoCompletaService {
    private final ConsultaContabil acesso;
    private final LancamentoContabilService escrituracao;
    private final LancamentoConsultaService consultas;
    private final ExercicioContabilRepository exercicios;
    private final PeriodoContabilRepository periodos;
    private final JdbcTemplate jdbc;
    private final CalendarioContabilService calendario;

    public record Linha(@NotNull UUID contaId, @NotNull TipoPartida tipo,
                        @NotNull @Positive @Digits(integer=17, fraction=2) BigDecimal valor,
                        @Size(max=500) String historico) {}
    public record Dados(@NotNull LocalDate data, @NotBlank @Size(max=500) String historico,
                        @NotNull @Size(min=2,max=200) List<@Valid Linha> partidas) {}

    @Transactional(isolation=Isolation.READ_COMMITTED)
    public Resumo confirmar(UUID empresa, UUID usuario, UUID operacao, Dados dados) {
        acesso.usuarioAtivo(usuario);
        acesso.empresaDoUsuario(empresa, usuario);
        // Serialize retries before reading their committed result, including a concurrent lost response.
        jdbc.queryForObject("select pg_advisory_xact_lock(hashtextextended(?, 0))", Object.class,
                "sysfati:confirmacao:" + empresa + ":" + operacao);
        String hash = hash(dados);
        var anterior = jdbc.query("select lancamento_id,conteudo_sha256 from operacao_lancamento where empresa_id=? and operacao_id=?",
                (rs, i) -> Map.entry(rs.getObject(1, UUID.class), rs.getString(2)), empresa, operacao);
        if (!anterior.isEmpty()) {
            if (!anterior.getFirst().getValue().equals(hash)) throw new Conflito("Identificador já utilizado para outro lançamento. Consulte a operação original.");
            return consultas.consultar(empresa, usuario, anterior.getFirst().getKey()).lancamento();
        }
        if (dados == null || dados.data() == null || dados.partidas() == null || dados.partidas().size() < 2 || dados.partidas().size() > 200)
            throw new RegraViolada("Informe data e entre duas e 200 partidas.");
        var ano = exercicios.findByEmpresaIdAndAno(empresa, (short) dados.data().getYear())
                .orElseThrow(() -> new Conflito("Exercício da data não cadastrado. Crie o exercício no Contexto contábil."));
        var periodo = periodos.findAllByEmpresaIdAndExercicioIdOrderByMes(empresa, ano.getId()).stream()
                .filter(p -> !dados.data().isBefore(p.getDataInicio()) && !dados.data().isAfter(p.getDataFim()))
                .findFirst().orElseThrow(() -> new Conflito("Competência da data não disponível. Confira o início da escrituração."));
        calendario.prepararContinuidadeVazia(empresa, usuario, ano.getId());
        escrituracao.validarContinuidade(empresa, ano);
        var lancamento = escrituracao.criarRascunho(empresa, usuario, ano.getId(), periodo.getId(), dados.data(), dados.historico());
        for (var linha : dados.partidas())
            escrituracao.adicionarPartida(empresa, usuario, lancamento.getId(), linha.contaId(), linha.tipo(), linha.valor(), linha.historico());
        var confirmado = escrituracao.confirmarLancamento(empresa, usuario, lancamento.getId());
        jdbc.update("insert into operacao_lancamento(empresa_id,operacao_id,conteudo_sha256,lancamento_id) values (?,?,?,?)",
                empresa, operacao, hash, confirmado.getId());
        return Resumo.de(confirmado);
    }

    @Transactional(readOnly=true)
    public Resumo consultar(UUID empresa, UUID usuario, UUID operacao) {
        acesso.usuarioAtivo(usuario);
        acesso.empresaDoUsuario(empresa, usuario);
        var ids = jdbc.query("select lancamento_id from operacao_lancamento where empresa_id=? and operacao_id=?",
                (rs, i) -> rs.getObject(1, UUID.class), empresa, operacao);
        if (ids.isEmpty()) throw new RecursoIndisponivel("Operação ainda não confirmada. Consulte novamente ou repita com o mesmo identificador e conteúdo.");
        return consultas.consultar(empresa, usuario, ids.getFirst()).lancamento();
    }

    private String hash(Dados dados) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(String.valueOf(dados).getBytes(StandardCharsets.UTF_8))); }
        catch (java.security.NoSuchAlgorithmException ex) { throw new IllegalStateException(ex); }
    }
}
