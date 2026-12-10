package br.com.sysfati.application.contabil.service;

import br.com.sysfati.domain.contabil.entity.ContaContabil;
import br.com.sysfati.domain.contabil.ErroContabil.RegraViolada;
import br.com.sysfati.domain.contabil.repository.ContaContabilRepository;
import br.com.sysfati.domain.contabil.repository.PlanoContasRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class CadastroContasService {
    private final ConsultaContabil acesso;
    private final ContaContabilRepository contas;
    private final PlanoContasRepository planos;
    private final AuditoriaCadastroContabil auditoria;
    private final EntityManager em;
    private final org.springframework.jdbc.core.JdbcTemplate jdbc;

    public record Cadastro(String codigo, String descricao, String referencia, boolean ativa,
                           br.com.sysfati.domain.contabil.enums.ClassificacaoDFC classificacaoDFC) {
        public Cadastro(String codigo, String descricao, String referencia, boolean ativa) { this(codigo, descricao, referencia, ativa, null); }
    }

    @Transactional
    public void salvar(UUID empresaId, UUID usuarioId, List<Cadastro> entradas) {
        acesso.validarEmpresaAtiva(acesso.bloquearEmpresa(empresaId, usuarioId, LockModeType.PESSIMISTIC_WRITE));
        if (entradas == null || entradas.isEmpty() || entradas.size() > 2000) throw new RegraViolada("Informe de 1 a 2000 contas.");
        var plano = planos.findByEmpresaId(empresaId).orElseThrow(() -> new RegraViolada("Plano não encontrado."));
        var existentes = contas.findAllByPlanoContasIdOrderByCodigoAsc(plano.getId()).stream()
                .collect(Collectors.toMap(ContaContabil::getCodigo, Function.identity()));
        jdbc.query("select codigo, classificacao_dfc from conta_contabil where plano_contas_id=? and classificacao_dfc is not null", rs -> {
            existentes.get(rs.getString(1)).classificarDFC(br.com.sysfati.domain.contabil.enums.ClassificacaoDFC.valueOf(rs.getString(2)));
        }, plano.getId());
        Set<String> codigos = new HashSet<>();
        // Valida todo o lote antes de alterar qualquer conta.
        Map<UUID, br.com.sysfati.domain.contabil.enums.ClassificacaoDFC> classificacoes = new HashMap<>();
        for (Cadastro entrada : entradas) {
            if (entrada == null || entrada.codigo() == null || !entrada.codigo().matches("[0-9]+(?:\\.[0-9]+)*")
                    || entrada.codigo().length() > 30 || !codigos.add(entrada.codigo()))
                throw new RegraViolada("Código inválido ou repetido no lote.");
            if (entrada.descricao() == null || entrada.descricao().isBlank() || entrada.descricao().length() > 200
                    || entrada.descricao().indexOf('\0') >= 0) throw new RegraViolada("Descrição obrigatória, com até 200 caracteres.");
            if (!existentes.containsKey(entrada.codigo())) {
                var referencia = existentes.get(entrada.referencia());
                if (referencia == null || !referencia.getAtiva() || referencia.getContaPaiId() == null)
                    throw new RegraViolada("Nova conta exige referência ativa do mesmo plano, abaixo de um grupo.");
                var pai = existentes.values().stream().filter(c -> c.getId().equals(referencia.getContaPaiId())).findFirst().orElseThrow();
                if (!entrada.codigo().startsWith(pai.getCodigo() + "."))
                    throw new RegraViolada("Código deve pertencer ao grupo " + pai.getCodigo() + ".");
            }
            var base = existentes.getOrDefault(entrada.codigo(), existentes.get(entrada.referencia()));
            if (entrada.classificacaoDFC() == br.com.sysfati.domain.contabil.enums.ClassificacaoDFC.CAIXA
                    && (base.getTipo() != br.com.sysfati.domain.contabil.enums.TipoConta.ANALITICA
                    || base.getGrupo() != br.com.sysfati.domain.contabil.enums.GrupoConta.ATIVO || base.getContaRedutora()))
                throw new RegraViolada("Caixa exige conta analítica de ativo, não redutora.");
        }
        for (Cadastro entrada : entradas) {
            ContaContabil conta = existentes.get(entrada.codigo());
            Object anterior = null;
            if (conta == null) {
                conta = ContaContabil.personalizada(existentes.get(entrada.referencia()), entrada.codigo(), entrada.descricao().trim(), entrada.ativa());
                em.persist(conta);
            } else {
                em.refresh(conta, LockModeType.PESSIMISTIC_WRITE);
                anterior = Map.of("descricao", conta.getNome(), "ativa", conta.getAtiva(), "classificacaoDFC", conta.getClassificacaoDFC());
                conta.editarCadastro(entrada.descricao().trim(), entrada.ativa());
            }
            if (entrada.classificacaoDFC() != null) conta.classificarDFC(entrada.classificacaoDFC());
            classificacoes.put(conta.getId(), conta.getClassificacaoDFC());
            auditoria.registrar(empresaId, usuarioId, "conta_contabil", conta.getId(), "SALVAR_CONTA", anterior, entrada);
        }
        em.flush();
        classificacoes.forEach((id, classe) -> jdbc.update("update conta_contabil set classificacao_dfc=? where id=? and plano_contas_id=?", classe.name(), id, plano.getId()));
    }
}
