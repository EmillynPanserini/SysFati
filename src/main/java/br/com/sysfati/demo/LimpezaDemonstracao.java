package br.com.sysfati.demo;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.Array;
import java.util.List;
import java.util.UUID;

/**
 * Exclui as contas temporárias expiradas e tudo o que pertence a elas, numa única transação por lote.
 * <p>
 * As travas de imutabilidade do schema (auditoria, partidas, lançamentos e calendário) impedem exclusões pela
 * aplicação. Só aqui, no perfil {@code demo}, elas são suspensas com {@code ALTER TABLE ... DISABLE TRIGGER},
 * que é transacional no PostgreSQL: a suspensão só vale dentro desta transação (as tabelas ficam bloqueadas para
 * escrita das demais) e as travas voltam a valer antes do commit. Em qualquer falha, o rollback desfaz a
 * exclusão e a suspensão. Somente contas com o e-mail reservado da demonstração e criadas antes do prazo são
 * selecionadas; nenhuma outra linha é tocada.
 */
@Component
@Profile("demo")
public class LimpezaDemonstracao {

    private static final Logger LOG = LoggerFactory.getLogger(LimpezaDemonstracao.class);
    private static final List<String> TRAVAS = List.of(
            "auditoria_evento trg_auditoria_imutavel",
            "partida_contabil trg_partida_somente_em_rascunho",
            "lancamento_contabil trg_validar_transicao_lancamento",
            "periodo_contabil trg_proteger_calendario_periodos",
            "exercicio_contabil trg_proteger_ordem_exercicios");

    private final JdbcTemplate jdbc;
    private final TransactionTemplate transacao;
    private final ConfiguracaoDemonstracao config;

    LimpezaDemonstracao(JdbcTemplate jdbc, PlatformTransactionManager transacoes, ConfiguracaoDemonstracao config) {
        this.jdbc = jdbc;
        this.config = config;
        this.transacao = new TransactionTemplate(transacoes);
        transacao.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    }

    @Scheduled(initialDelayString = "${sysfati.demo.limpeza-inicial:PT1M}",
            fixedDelayString = "${sysfati.demo.limpeza-intervalo:PT1H}")
    void agendada() {
        try {
            int total = excluirExpiradas();
            if (total > 0) {
                LOG.info("Demonstração: {} conta(s) temporária(s) expirada(s) excluída(s).", total);
            }
        } catch (DataAccessException e) {
            // Sem detalhes do banco no log; a próxima execução tenta de novo.
            LOG.warn("Demonstração: limpeza adiada ({}).", e.getClass().getSimpleName());
        }
    }

    /** Exclui um lote de contas expiradas. Devolve quantas contas foram excluídas. */
    public int excluirExpiradas() {
        Integer excluidas = transacao.execute(status -> {
            jdbc.execute("set local lock_timeout = '5s'");
            List<UUID> usuarios = jdbc.queryForList("""
                    select id from usuario
                    where email like ? and email like ? and criado_em < now() - make_interval(hours => ?)
                    order by criado_em limit ? for update skip locked
                    """, UUID.class, ConfiguracaoDemonstracao.PREFIXO_EMAIL + "%",
                    "%" + ConfiguracaoDemonstracao.DOMINIO_EMAIL, config.validadeHoras(), config.maxExclusoesPorLimpeza());
            if (usuarios.isEmpty()) {
                return 0;
            }
            TRAVAS.forEach(trava -> alterarTrava(trava, "disable"));
            excluir(usuarios);
            TRAVAS.forEach(trava -> alterarTrava(trava, "enable"));
            return usuarios.size();
        });
        return excluidas == null ? 0 : excluidas;
    }

    private void alterarTrava(String trava, String acao) {
        String[] partes = trava.split(" ");
        // Nomes fixos desta classe, nunca vindos de requisição.
        jdbc.execute("alter table " + partes[0] + " " + acao + " trigger " + partes[1]);
    }

    private void excluir(List<UUID> usuarios) {
        Object[] ids = usuarios.toArray();
        List<UUID> empresas = jdbc.queryForList("select id from empresa where usuario_id = any(?)", UUID.class,
                (Object) array(ids));
        Object empresasArray = array(empresas.toArray());
        Object usuariosArray = array(ids);
        String porEmpresa = " where empresa_id = any(?)";
        for (String tabela : List.of("alocacao_estoque", "lote_estoque", "movimento_estoque", "produto_estoque",
                "operacao_lancamento")) {
            jdbc.update("delete from " + tabela + porEmpresa, empresasArray);
        }
        jdbc.update("delete from classificacao_fluxo_caixa where lancamento_id in "
                + "(select id from lancamento_contabil where empresa_id = any(?))", empresasArray);
        jdbc.update("delete from partida_contabil where lancamento_id in "
                + "(select id from lancamento_contabil where empresa_id = any(?))", empresasArray);
        jdbc.update("delete from lancamento_contabil where estorno_de_id is not null and empresa_id = any(?)",
                empresasArray);
        jdbc.update("delete from lancamento_contabil" + porEmpresa, empresasArray);
        jdbc.update("delete from sequencia_lancamento" + porEmpresa, empresasArray);
        jdbc.update("delete from periodo_contabil" + porEmpresa, empresasArray);
        jdbc.update("update exercicio_contabil set exercicio_origem_id = null where exercicio_origem_id is not null"
                + " and empresa_id = any(?)", empresasArray);
        jdbc.update("delete from exercicio_contabil" + porEmpresa, empresasArray);
        String contas = " where plano_contas_id in (select id from plano_contas where empresa_id = any(?))";
        jdbc.update("update conta_contabil set conta_pai_id = null, conta_redutora = false, conta_reduzida_id = null"
                + contas, empresasArray);
        jdbc.update("delete from conta_contabil" + contas, empresasArray);
        jdbc.update("delete from plano_contas" + porEmpresa, empresasArray);
        jdbc.update("delete from auditoria_evento where empresa_id = any(?) or usuario_id = any(?)"
                + " or (entidade = 'USUARIO' and entidade_id = any(?))", empresasArray, usuariosArray, usuariosArray);
        jdbc.update("delete from empresa where id = any(?)", empresasArray);
        jdbc.update("delete from usuario where id = any(?)", usuariosArray);
    }

    private Array array(Object[] ids) {
        return jdbc.execute((java.sql.Connection conexao) -> conexao.createArrayOf("uuid", ids));
    }
}
