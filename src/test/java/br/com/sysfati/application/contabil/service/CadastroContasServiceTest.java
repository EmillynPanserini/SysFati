package br.com.sysfati.application.contabil.service;

import br.com.sysfati.application.contabil.service.CadastroContasService.Cadastro;
import br.com.sysfati.domain.contabil.entity.*;
import br.com.sysfati.domain.contabil.repository.*;
import br.com.sysfati.infrastructure.excel.PlanilhaExcel;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
@ActiveProfiles("test")
@Transactional
class CadastroContasServiceTest {
    @Autowired CadastroContasService cadastro;
    @Autowired PlanoContasService planos;
    @Autowired UsuarioRepository usuarios;
    @Autowired EmpresaRepository empresas;
    @Autowired ContaContabilRepository contas;

    private record Contexto(UUID empresa, UUID usuario, UUID plano, ContaContabil referencia) {}
    private Contexto contexto() {
        var usuario = usuarios.saveAndFlush(new Usuario("Teste", UUID.randomUUID() + "@example.test", "hash"));
        var empresa = empresas.saveAndFlush(new Empresa(usuario, "Empresa Teste", "Teste", null));
        var plano = planos.provisionar(empresa.getId(), usuario.getId());
        var referencia = contas.findAllByPlanoContasIdOrderByCodigoAsc(plano.getId()).stream()
                .filter(c -> c.getContaPaiId() != null && c.getTipo().name().equals("ANALITICA") && !c.getContaRedutora()).findFirst().orElseThrow();
        return new Contexto(empresa.getId(), usuario.getId(), plano.getId(), referencia);
    }

    @Test void criaContaPersonalizadaEEditaSemAlterarClassificacao() {
        var c = contexto();
        String codigo = c.referencia().getCodigo() + "99";
        cadastro.salvar(c.empresa(), c.usuario(), List.of(new Cadastro(codigo, "Nova conta", c.referencia().getCodigo(), true)));
        var nova = contas.findByPlanoContasIdAndCodigo(c.plano(), codigo).orElseThrow();
        assertNull(nova.getModeloContaId());
        assertEquals(c.referencia().getContaPaiId(), nova.getContaPaiId());
        assertEquals(c.referencia().getNatureza(), nova.getNatureza());
        cadastro.salvar(c.empresa(), c.usuario(), List.of(new Cadastro(codigo, "Conta editada", "", false)));
        assertEquals("Conta editada", nova.getNome());
        assertFalse(nova.getAtiva());
        assertEquals(c.referencia().getGrupo(), nova.getGrupo());
        assertTrue(planos.consultar(c.empresa(), c.usuario()).contas().stream().anyMatch(a -> a.codigo().equals(codigo)));
    }

    @Test void rejeitaLoteInteiroAntesDeAlterarUmaConta() {
        var c = contexto();
        String nome = c.referencia().getNome();
        assertThrows(RuntimeException.class, () -> cadastro.salvar(c.empresa(), c.usuario(), List.of(
                new Cadastro(c.referencia().getCodigo(), "Não persistir", "", true),
                new Cadastro("999.999", "Inválida", "inexistente", true))));
        assertEquals(nome, c.referencia().getNome());
        assertTrue(contas.findByPlanoContasIdAndCodigo(c.plano(), "999.999").isEmpty());
    }

    @Test void rejeitaUsuarioDeOutraEmpresa() {
        var c = contexto();
        var outro = usuarios.saveAndFlush(new Usuario("Outro", UUID.randomUUID() + "@example.test", "hash"));
        assertThrows(RuntimeException.class, () -> cadastro.salvar(c.empresa(), outro.getId(),
                List.of(new Cadastro(c.referencia().getCodigo(), "Intrusão", "", true))));
    }

    @Test void excelPreservaTextoERecusaCabecalhoInvalido() {
        var header = List.of("codigo", "descricao", "referencia", "ativa");
        var linha = List.of("1.01.001", "=Não executar", "1.01.002", "true");
        var arquivo = PlanilhaExcel.escrever("Plano", List.of(header, linha));
        assertEquals(List.of(linha), PlanilhaExcel.ler(arquivo, header));
        assertThrows(RuntimeException.class, () -> PlanilhaExcel.ler(arquivo, List.of("errado")));
        assertThrows(RuntimeException.class, () -> PlanilhaExcel.ler("invalido", header));
    }
}
