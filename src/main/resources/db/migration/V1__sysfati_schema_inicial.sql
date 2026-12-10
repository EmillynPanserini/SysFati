-- V1: estrutura inicial do SysFati 1.0.0.
-- Primeira migration do histórico próprio do SysFati; as próximas seguem V2, V3...
-- Contém tabelas, funções, triggers, constraints, índices e o modelo padrão do plano de contas.
-- Nomes sem schema: os objetos são criados no schema corrente da migração.
SET check_function_bodies = false;

-- ===== Estrutura: tabelas, tipos, funções, views e sequências =====
--
--

--
-- Name: bloquear_e_validar_exercicios(uuid, boolean); Type: FUNCTION; Schema: public; Owner: -
--

CREATE FUNCTION bloquear_e_validar_exercicios(p_empresa uuid, p_aguardar boolean) RETURNS integer
    LANGUAGE plpgsql
    AS $$

DECLARE

    chave BIGINT := hashtextextended('sysfati:exercicios:' || p_empresa::text, 0);

    ultimo INTEGER;

    lacunas TEXT;

BEGIN

    IF current_setting('transaction_isolation') <> 'read committed' THEN

        RAISE EXCEPTION 'A alteração da continuidade anual exige READ COMMITTED.';

    END IF;

    IF p_aguardar THEN

        PERFORM pg_advisory_xact_lock(chave);

    ELSIF NOT pg_try_advisory_xact_lock(chave) THEN

        -- O DELETE já bloqueou a linha. Evite esperar por um fechamento que precise dessa linha.

        RAISE EXCEPTION 'O calendário anual está em uso. Tente a exclusão novamente.'

            USING ERRCODE = '55P03';

    END IF;

    SELECT max(ano),

           string_agg(format('%s a %s (entre %s e %s)', anterior + 1, ano - 1, anterior, ano),

                      ', ' ORDER BY ano) FILTER (WHERE ano > anterior + 1)

        INTO ultimo, lacunas

    FROM (

        SELECT e.ano::integer AS ano, lag(e.ano::integer) OVER (ORDER BY e.ano) AS anterior

        FROM exercicio_contabil e WHERE e.empresa_id = p_empresa

    ) anos;

    IF lacunas IS NOT NULL THEN

        RAISE EXCEPTION 'Calendário anual legado com exercícios ausentes: %. Requer regularização administrativa.', lacunas

            USING ERRCODE = '23514', CONSTRAINT = 'ck_exercicio_lacuna_legada';

    END IF;

    RETURN ultimo;

END;

$$;

--
-- Name: exigir_contabilizacao_estoque(); Type: FUNCTION; Schema: public; Owner: -
--

CREATE FUNCTION exigir_contabilizacao_estoque() RETURNS trigger
    LANGUAGE plpgsql
    AS $$

DECLARE

    movimento movimento_estoque%ROWTYPE;

BEGIN

    SELECT * INTO movimento FROM movimento_estoque WHERE id = NEW.id;

    IF NOT FOUND THEN

        RETURN NULL;

    END IF;

    IF NOT EXISTS (

        SELECT 1 FROM lancamento_contabil l

        JOIN exercicio_contabil e ON e.id = l.exercicio_id AND e.empresa_id = l.empresa_id

        WHERE l.id = movimento.lancamento_id AND l.empresa_id = movimento.empresa_id

          AND l.exercicio_id = movimento.exercicio_id AND l.periodo_id = movimento.periodo_id

          AND l.data = movimento.data

          AND (l.status = 'CONFIRMADO' OR EXISTS (

              SELECT 1 FROM estorno_operacional_efetivo e WHERE e.original_id = l.id

          ))

          AND (l.origem = 'ESTOQUE' OR (

              l.origem = 'ABERTURA' AND movimento.tipo = 'ENTRADA'

              AND e.exercicio_origem_id IS NULL

              AND NOT EXISTS (SELECT 1 FROM exercicio_contabil anterior

                              WHERE anterior.empresa_id = e.empresa_id AND anterior.ano < e.ano)

          ))

        FOR SHARE OF l

    ) THEN

        RAISE EXCEPTION 'Movimento de estoque exige contabilização confirmada na mesma empresa e data.'

            USING ERRCODE = '23514', CONSTRAINT = 'ck_movimento_estoque_contabilizado';

    END IF;

    RETURN NULL;

END;

$$;

--
-- Name: impedir_alteracao_auditoria(); Type: FUNCTION; Schema: public; Owner: -
--

CREATE FUNCTION impedir_alteracao_auditoria() RETURNS trigger
    LANGUAGE plpgsql
    AS $$

BEGIN

    RAISE EXCEPTION

        'Registros de auditoria não podem ser alterados ou excluídos.';

RETURN NULL;

END;

$$;

--
-- Name: primeiro_mes_escrituracao(uuid); Type: FUNCTION; Schema: public; Owner: -
--

CREATE FUNCTION primeiro_mes_escrituracao(p_exercicio uuid) RETURNS integer
    LANGUAGE sql STABLE
    AS $$

    SELECT CASE WHEN e.exercicio_origem_id IS NOT NULL THEN 1 ELSE COALESCE(

        (SELECT extract(month FROM min(l.data))::integer FROM lancamento_contabil l

         WHERE l.exercicio_id = e.id AND l.origem = 'ABERTURA' AND l.status IN ('CONFIRMADO', 'ESTORNADO')),

        (SELECT min(p.mes)::integer FROM periodo_contabil p WHERE p.exercicio_id = e.id)

    ) END

    FROM exercicio_contabil e WHERE e.id = p_exercicio

$$;

--
-- Name: proteger_abertura_com_lotes_iniciais(); Type: FUNCTION; Schema: public; Owner: -
--

CREATE FUNCTION proteger_abertura_com_lotes_iniciais() RETURNS trigger
    LANGUAGE plpgsql
    AS $$

BEGIN

    IF OLD.origem = 'ABERTURA' AND NEW.status = 'ESTORNADO' AND EXISTS (

        SELECT 1 FROM movimento_estoque

        WHERE empresa_id = OLD.empresa_id AND lancamento_id = OLD.id

    ) THEN

        RAISE EXCEPTION 'A abertura vinculada a lotes iniciais exige reversão pelo módulo de estoque.'

            USING ERRCODE = '23514', CONSTRAINT = 'ck_abertura_estoque_sem_estorno';

    END IF;

    RETURN NEW;

END;

$$;

--
-- Name: proteger_calendario_periodos(); Type: FUNCTION; Schema: public; Owner: -
--

CREATE FUNCTION proteger_calendario_periodos() RETURNS trigger
    LANGUAGE plpgsql
    AS $$

DECLARE

    exercicio UUID;

    mes_alvo INTEGER;

    estado VARCHAR(12);

BEGIN

    IF TG_OP = 'UPDATE' THEN

        IF (NEW.id, NEW.exercicio_id, NEW.empresa_id, NEW.ano, NEW.mes, NEW.data_inicio, NEW.data_fim)

            IS DISTINCT FROM (OLD.id, OLD.exercicio_id, OLD.empresa_id, OLD.ano, OLD.mes, OLD.data_inicio, OLD.data_fim) THEN

            RAISE EXCEPTION 'A identidade da competência contábil é imutável.'

                USING ERRCODE = '23514', CONSTRAINT = 'ck_periodo_identidade_calendario';

        END IF;

        IF NEW.status = OLD.status THEN

            RETURN NEW;

        END IF;

    END IF;

    IF current_setting('transaction_isolation') <> 'read committed' THEN

        RAISE EXCEPTION 'A alteração do calendário exige READ COMMITTED.';

    END IF;

    IF TG_OP = 'DELETE' THEN

        exercicio := OLD.exercicio_id;

        mes_alvo := OLD.mes;

    ELSE

        exercicio := NEW.exercicio_id;

        mes_alvo := NEW.mes;

    END IF;

    SELECT e.status INTO estado FROM exercicio_contabil e WHERE e.id = exercicio FOR NO KEY UPDATE;

    IF TG_OP IN ('INSERT', 'DELETE') AND (

        estado = 'ENCERRADO' OR EXISTS (

            SELECT 1 FROM periodo_contabil p WHERE p.exercicio_id = exercicio

                AND p.mes >= mes_alvo AND p.status = 'ENCERRADO'

        )

    ) THEN

        RAISE EXCEPTION 'A alteração afetaria calendário já encerrado.'

            USING ERRCODE = '23514', CONSTRAINT = 'ck_periodo_calendario_encerrado';

    END IF;

    IF TG_OP = 'DELETE' THEN

        RETURN OLD;

    END IF;

    IF NEW.status = 'ENCERRADO' AND (

        TG_OP = 'INSERT' OR EXISTS (

            SELECT 1 FROM generate_series(primeiro_mes_escrituracao(exercicio), mes_alvo - 1) m(mes)

            WHERE NOT EXISTS (SELECT 1 FROM periodo_contabil p WHERE p.exercicio_id = exercicio AND p.mes = m.mes)

        )

    ) THEN

        RAISE EXCEPTION 'O encerramento exige calendário sem lacunas desde o início da escrituração.'

            USING ERRCODE = '23514', CONSTRAINT = 'ck_periodo_calendario_continuo';

    END IF;

    RETURN NEW;

END;

$$;

--
-- Name: proteger_ordem_exercicios(); Type: FUNCTION; Schema: public; Owner: -
--

CREATE FUNCTION proteger_ordem_exercicios() RETURNS trigger
    LANGUAGE plpgsql
    AS $$

DECLARE

    ultimo INTEGER;

BEGIN

    IF TG_OP = 'UPDATE' THEN

        IF (NEW.id, NEW.empresa_id, NEW.ano) IS DISTINCT FROM (OLD.id, OLD.empresa_id, OLD.ano) THEN

            RAISE EXCEPTION 'A identidade do exercício contábil é imutável.'

                USING ERRCODE = '23514', CONSTRAINT = 'ck_exercicio_identidade_calendario';

        END IF;

        RETURN NEW;

    END IF;

    IF TG_OP = 'DELETE' THEN

        ultimo := bloquear_e_validar_exercicios(OLD.empresa_id, false);

        -- Rejeite dependências antes que a FK tente bloquear períodos na ordem inversa à do fechamento.

        IF OLD.ano <> ultimo OR OLD.status = 'ENCERRADO' OR OLD.exercicio_origem_id IS NOT NULL OR EXISTS (

            SELECT 1 FROM periodo_contabil p WHERE p.exercicio_id = OLD.id

        ) THEN

            RAISE EXCEPTION 'Somente o último exercício aberto, sem períodos ou vínculo de continuidade, pode ser excluído.'

                USING ERRCODE = '23514', CONSTRAINT = 'ck_exercicio_exclusao_continuidade';

        END IF;

        RETURN OLD;

    END IF;

    ultimo := bloquear_e_validar_exercicios(NEW.empresa_id, true);

    -- A unicidade já trata a duplicação do último ano. A soma usa INTEGER, inclusive no limite de 9999.

    IF ultimo IS NOT NULL AND NEW.ano <> ultimo AND (ultimo = 9999 OR NEW.ano <> ultimo + 1) THEN

        IF ultimo = 9999 AND NEW.ano > ultimo THEN

            RAISE EXCEPTION 'O calendário anual já atingiu o último ano suportado (9999).'

                USING ERRCODE = '23514', CONSTRAINT = 'ck_exercicio_ordem_calendario';

        END IF;

        RAISE EXCEPTION 'Ano % fora da sequência do calendário. Último exercício cadastrado: %.', NEW.ano, ultimo

            USING ERRCODE = '23514', CONSTRAINT = 'ck_exercicio_ordem_calendario';

    END IF;

    RETURN NEW;

END;

$$;

--
-- Name: proteger_partida_lancamento_rascunho(); Type: FUNCTION; Schema: public; Owner: -
--

CREATE FUNCTION proteger_partida_lancamento_rascunho() RETURNS trigger
    LANGUAGE plpgsql
    AS $$

DECLARE

    v_status VARCHAR(12);

BEGIN

    IF TG_OP = 'UPDATE' AND NEW.lancamento_id <> OLD.lancamento_id THEN

        RAISE EXCEPTION 'Não é permitido transferir uma partida entre lançamentos.';

    END IF;

    SELECT status

      INTO v_status

      FROM lancamento_contabil

     WHERE id = CASE WHEN TG_OP = 'DELETE' THEN OLD.lancamento_id ELSE NEW.lancamento_id END

     FOR UPDATE;

    IF v_status IS DISTINCT FROM 'RASCUNHO' THEN

        RAISE EXCEPTION 'Partidas só podem ser incluídas, alteradas ou excluídas enquanto o lançamento estiver em rascunho.';

    END IF;

    IF TG_OP = 'DELETE' THEN

        RETURN OLD;

    END IF;

    RETURN NEW;

END;

$$;

--
-- Name: validar_transicao_lancamento(); Type: FUNCTION; Schema: public; Owner: -
--

CREATE FUNCTION validar_transicao_lancamento() RETURNS trigger
    LANGUAGE plpgsql
    AS $$

DECLARE

    v_periodo periodo_contabil%ROWTYPE;

    v_exercicio exercicio_contabil%ROWTYPE;

    v_empresa_ativa BOOLEAN;

    v_quantidade BIGINT;

    v_debitos NUMERIC;

    v_creditos NUMERIC;

    v_contas_invalidas BIGINT;

BEGIN

    IF TG_OP = 'DELETE' THEN

        IF OLD.status <> 'RASCUNHO' THEN

            RAISE EXCEPTION 'Lançamentos confirmados ou estornados não podem ser excluídos.';

        END IF;

        RETURN OLD;

    END IF;

    IF OLD.status IN ('CONFIRMADO', 'ESTORNADO') THEN

        IF NOT (OLD.status = 'CONFIRMADO' AND NEW.status = 'ESTORNADO'

                AND (to_jsonb(NEW) - 'status') = (to_jsonb(OLD) - 'status')) THEN

            RAISE EXCEPTION 'Lançamentos confirmados são imutáveis; utilize o procedimento de estorno.';

        END IF;

        IF NOT EXISTS (

            SELECT 1

              FROM lancamento_contabil e

             WHERE e.estorno_de_id = OLD.id

               AND e.empresa_id = OLD.empresa_id

               AND e.status = 'CONFIRMADO'

               AND e.origem = 'ESTORNO'

        ) THEN

            RAISE EXCEPTION 'O lançamento só pode ser marcado como estornado após a confirmação do lançamento de estorno correspondente.';

        END IF;

        RETURN NEW;

    END IF;

    IF OLD.status = 'RASCUNHO' AND NEW.status = 'RASCUNHO' THEN

        RETURN NEW;

    END IF;

    IF OLD.status <> 'RASCUNHO' OR NEW.status <> 'CONFIRMADO' THEN

        RAISE EXCEPTION 'Transição de status de lançamento inválida.';

    END IF;

    IF NEW.numero IS NULL OR NEW.confirmado_em IS NULL OR NEW.confirmado_por IS NULL THEN

        RAISE EXCEPTION 'A confirmação exige número, data/hora e usuário responsável.';

    END IF;

    SELECT * INTO v_periodo

      FROM periodo_contabil

     WHERE id = NEW.periodo_id

       AND empresa_id = NEW.empresa_id

       AND exercicio_id = NEW.exercicio_id

     FOR SHARE;

    IF NOT FOUND OR v_periodo.status <> 'ABERTO'

       OR NEW.data < v_periodo.data_inicio OR NEW.data > v_periodo.data_fim THEN

        RAISE EXCEPTION 'O lançamento deve pertencer a um período aberto e sua data deve estar dentro do período.';

    END IF;

    SELECT * INTO v_exercicio

      FROM exercicio_contabil

     WHERE id = NEW.exercicio_id

       AND empresa_id = NEW.empresa_id

     FOR SHARE;

    IF NOT FOUND OR v_exercicio.status <> 'ABERTO' THEN

        RAISE EXCEPTION 'Não é possível confirmar lançamentos em exercício encerrado.';

    END IF;

    SELECT ativa INTO v_empresa_ativa

      FROM empresa

     WHERE id = NEW.empresa_id

     FOR SHARE;

    IF v_empresa_ativa IS DISTINCT FROM TRUE THEN

        RAISE EXCEPTION 'Não é possível confirmar lançamentos para empresa inativa ou arquivada.';

    END IF;

    SELECT COUNT(*),

           COALESCE(SUM(valor) FILTER (WHERE tipo = 'DEBITO'), 0),

           COALESCE(SUM(valor) FILTER (WHERE tipo = 'CREDITO'), 0)

      INTO v_quantidade, v_debitos, v_creditos

      FROM partida_contabil

     WHERE lancamento_id = NEW.id;

    IF v_quantidade < 2 THEN

        RAISE EXCEPTION 'Um lançamento contábil deve possuir pelo menos duas partidas.';

    END IF;

    IF v_debitos <> v_creditos THEN

        RAISE EXCEPTION 'Lançamento desbalanceado: débitos (%) diferentes de créditos (%).', v_debitos, v_creditos;

    END IF;

    SELECT COUNT(*) INTO v_contas_invalidas

      FROM partida_contabil p

      JOIN conta_contabil c

        ON c.id = p.conta_contabil_id

       AND c.plano_contas_id = p.plano_contas_id

     WHERE p.lancamento_id = NEW.id

       AND (c.ativa IS NOT TRUE OR c.tipo <> 'ANALITICA');

    IF v_contas_invalidas > 0 THEN

        RAISE EXCEPTION 'Todas as partidas devem utilizar contas analíticas ativas do plano de contas do lançamento.';

    END IF;

    RETURN NEW;

END;

$$;

--
-- Name: alocacao_estoque; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE alocacao_estoque (
    saida_id uuid NOT NULL,
    entrada_id uuid NOT NULL,
    empresa_id uuid NOT NULL,
    produto_id uuid NOT NULL,
    tipo_saida character varying(7) DEFAULT 'SAIDA'::character varying NOT NULL,
    quantidade numeric(19,6) NOT NULL,
    valor numeric NOT NULL,
    CONSTRAINT alocacao_estoque_quantidade_check CHECK (((quantidade > (0)::numeric) AND (quantidade <> 'NaN'::numeric))),
    CONSTRAINT alocacao_estoque_tipo_saida_check CHECK (((tipo_saida)::text = 'SAIDA'::text)),
    CONSTRAINT alocacao_estoque_valor_check CHECK (((valor >= (0)::numeric) AND (valor < 'Infinity'::numeric) AND (scale(valor) <= 2)))
);

--
-- Name: auditoria_evento; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE auditoria_evento (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    empresa_id uuid,
    usuario_id uuid,
    entidade character varying(80) NOT NULL,
    entidade_id uuid,
    acao character varying(40) NOT NULL,
    dados_anteriores jsonb,
    dados_novos jsonb,
    ocorrido_em timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    CONSTRAINT ck_auditoria_acao CHECK ((btrim((acao)::text) <> ''::text)),
    CONSTRAINT ck_auditoria_entidade CHECK ((btrim((entidade)::text) <> ''::text))
);

--
-- Name: classificacao_fluxo_caixa; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE classificacao_fluxo_caixa (
    lancamento_id uuid NOT NULL,
    operacional numeric(38,2) NOT NULL,
    investimento numeric(38,2) NOT NULL,
    financiamento numeric(38,2) NOT NULL
);

--
-- Name: conta_contabil; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE conta_contabil (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    plano_contas_id uuid NOT NULL,
    modelo_versao integer NOT NULL,
    modelo_conta_id uuid,
    conta_pai_id uuid,
    codigo character varying(30) NOT NULL,
    nome character varying(200) NOT NULL,
    grupo character varying(20) NOT NULL,
    natureza character varying(10) NOT NULL,
    tipo character varying(12) NOT NULL,
    ativa boolean DEFAULT true NOT NULL,
    conta_redutora boolean DEFAULT false NOT NULL,
    conta_reduzida_id uuid,
    classificacao_bp character varying(30),
    classificacao_dre character varying(30),
    classificacao_dfc character varying(20),
    CONSTRAINT ck_conta_classificacao_bp CHECK (((classificacao_bp IS NULL) OR ((classificacao_bp)::text = ANY ((ARRAY['ATIVO_CIRCULANTE'::character varying, 'ATIVO_NAO_CIRCULANTE'::character varying, 'PASSIVO_CIRCULANTE'::character varying, 'PASSIVO_NAO_CIRCULANTE'::character varying, 'PATRIMONIO_LIQUIDO'::character varying])::text[])))),
    CONSTRAINT ck_conta_classificacao_dre CHECK (((classificacao_dre IS NULL) OR ((classificacao_dre)::text = ANY ((ARRAY['RECEITA_BRUTA'::character varying, 'DEDUCOES_RECEITA'::character varying, 'CUSTOS'::character varying, 'DESPESAS_OPERACIONAIS'::character varying, 'RESULTADO_FINANCEIRO'::character varying, 'OUTRAS_RECEITAS'::character varying, 'OUTRAS_DESPESAS'::character varying, 'TRIBUTOS_SOBRE_RESULTADO'::character varying])::text[])))),
    CONSTRAINT ck_conta_codigo CHECK ((btrim((codigo)::text) <> ''::text)),
    CONSTRAINT ck_conta_dfc CHECK (((classificacao_dfc)::text = ANY ((ARRAY['CAIXA'::character varying, 'OPERACIONAL'::character varying, 'INVESTIMENTO'::character varying, 'FINANCIAMENTO'::character varying])::text[]))),
    CONSTRAINT ck_conta_grupo CHECK (((grupo)::text = ANY ((ARRAY['ATIVO'::character varying, 'PASSIVO'::character varying, 'PATRIMONIO_LIQUIDO'::character varying, 'RECEITA'::character varying, 'CUSTO'::character varying, 'DESPESA'::character varying])::text[]))),
    CONSTRAINT ck_conta_natureza CHECK (((natureza)::text = ANY ((ARRAY['DEVEDORA'::character varying, 'CREDORA'::character varying])::text[]))),
    CONSTRAINT ck_conta_nome CHECK ((btrim((nome)::text) <> ''::text)),
    CONSTRAINT ck_conta_redutora CHECK ((((conta_redutora = false) AND (conta_reduzida_id IS NULL)) OR ((conta_redutora = true) AND (conta_reduzida_id IS NOT NULL)))),
    CONSTRAINT ck_conta_tipo CHECK (((tipo)::text = ANY ((ARRAY['SINTETICA'::character varying, 'ANALITICA'::character varying])::text[])))
);

--
-- Name: empresa; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE empresa (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    usuario_id uuid NOT NULL,
    razao_social character varying(200) NOT NULL,
    nome_fantasia character varying(200),
    cnpj character varying(14),
    ativa boolean DEFAULT true NOT NULL,
    arquivada_em timestamp with time zone,
    arquivada_por uuid,
    motivo_arquivamento text,
    criado_em timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    CONSTRAINT ck_empresa_arquivamento CHECK ((((arquivada_em IS NULL) AND (arquivada_por IS NULL) AND (motivo_arquivamento IS NULL)) OR ((arquivada_em IS NOT NULL) AND (motivo_arquivamento IS NOT NULL) AND (btrim(motivo_arquivamento) <> ''::text) AND (ativa = false)))),
    CONSTRAINT ck_empresa_cnpj CHECK (((cnpj IS NULL) OR ((cnpj)::text ~ '^[0-9]{14}$'::text))),
    CONSTRAINT ck_empresa_razao_social CHECK ((btrim((razao_social)::text) <> ''::text))
);

--
-- Name: lancamento_contabil; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE lancamento_contabil (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    empresa_id uuid NOT NULL,
    exercicio_id uuid NOT NULL,
    periodo_id uuid NOT NULL,
    plano_contas_id uuid NOT NULL,
    data date NOT NULL,
    numero bigint,
    historico text NOT NULL,
    status character varying(12) DEFAULT 'RASCUNHO'::character varying NOT NULL,
    origem character varying(20) DEFAULT 'MANUAL'::character varying NOT NULL,
    criado_em timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    criado_por uuid,
    confirmado_em timestamp with time zone,
    confirmado_por uuid,
    estorno_de_id uuid,
    CONSTRAINT ck_lancamento_confirmacao CHECK (((((status)::text = 'RASCUNHO'::text) AND (numero IS NULL) AND (confirmado_em IS NULL) AND (confirmado_por IS NULL)) OR (((status)::text = ANY ((ARRAY['CONFIRMADO'::character varying, 'ESTORNADO'::character varying])::text[])) AND (numero IS NOT NULL) AND (confirmado_em IS NOT NULL) AND (confirmado_por IS NOT NULL)))),
    CONSTRAINT ck_lancamento_estorno_origem CHECK ((((origem)::text = 'ESTORNO'::text) = (estorno_de_id IS NOT NULL))),
    CONSTRAINT ck_lancamento_historico_nao_vazio CHECK ((length(btrim(historico)) > 0)),
    CONSTRAINT ck_lancamento_nao_estornar_a_si_proprio CHECK (((estorno_de_id IS NULL) OR (estorno_de_id <> id))),
    CONSTRAINT ck_lancamento_numero_positivo CHECK (((numero IS NULL) OR (numero > 0))),
    CONSTRAINT ck_lancamento_origem CHECK (((origem)::text = ANY ((ARRAY['MANUAL'::character varying, 'ESTOQUE'::character varying, 'ESTORNO'::character varying, 'ABERTURA'::character varying, 'ENCERRAMENTO'::character varying])::text[]))),
    CONSTRAINT ck_lancamento_status CHECK (((status)::text = ANY ((ARRAY['RASCUNHO'::character varying, 'CONFIRMADO'::character varying, 'ESTORNADO'::character varying])::text[])))
);

--
-- Name: TABLE lancamento_contabil; Type: COMMENT; Schema: public; Owner: -
--

COMMENT ON TABLE lancamento_contabil IS 'Cabeçalho do lançamento contábil. Rascunhos não possuem número; a numeração é atribuída na confirmação.';

--
-- Name: estorno_operacional_efetivo; Type: VIEW; Schema: public; Owner: -
--

CREATE VIEW estorno_operacional_efetivo AS
 SELECT o.empresa_id,
    o.id AS original_id,
    e.id AS lancamento_id,
    e.data,
    e.numero,
    e.confirmado_por AS usuario_id
   FROM (lancamento_contabil o
     JOIN lancamento_contabil e ON (((e.estorno_de_id = o.id) AND (e.empresa_id = o.empresa_id) AND (e.exercicio_id = o.exercicio_id) AND (e.data >= o.data))))
  WHERE (((o.origem)::text = 'ESTOQUE'::text) AND ((o.status)::text = 'ESTORNADO'::text) AND ((e.origem)::text = 'ESTORNO'::text) AND ((e.status)::text = 'CONFIRMADO'::text));

--
-- Name: exercicio_contabil; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE exercicio_contabil (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    empresa_id uuid NOT NULL,
    ano smallint NOT NULL,
    data_inicio date NOT NULL,
    data_fim date NOT NULL,
    status character varying(12) DEFAULT 'ABERTO'::character varying NOT NULL,
    criado_em timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    exercicio_origem_id uuid,
    CONSTRAINT ck_exercicio_ano CHECK (((ano >= 1900) AND (ano <= 9999))),
    CONSTRAINT ck_exercicio_continuidade_distinta CHECK ((exercicio_origem_id <> id)),
    CONSTRAINT ck_exercicio_datas CHECK (((data_inicio = make_date((ano)::integer, 1, 1)) AND (data_fim = make_date((ano)::integer, 12, 31)))),
    CONSTRAINT ck_exercicio_status CHECK (((status)::text = ANY ((ARRAY['ABERTO'::character varying, 'ENCERRADO'::character varying])::text[])))
);

--
-- Name: lote_estoque; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE lote_estoque (
    entrada_id uuid NOT NULL,
    empresa_id uuid NOT NULL,
    produto_id uuid NOT NULL,
    tipo_entrada character varying(7) DEFAULT 'ENTRADA'::character varying NOT NULL,
    custo_unitario numeric(19,8) NOT NULL,
    quantidade_restante numeric(19,6) NOT NULL,
    valor_restante numeric NOT NULL,
    CONSTRAINT lote_estoque_check CHECK (((quantidade_restante <> (0)::numeric) OR (valor_restante = (0)::numeric))),
    CONSTRAINT lote_estoque_custo_unitario_check CHECK (((custo_unitario > (0)::numeric) AND (custo_unitario <> 'NaN'::numeric))),
    CONSTRAINT lote_estoque_quantidade_restante_check CHECK (((quantidade_restante >= (0)::numeric) AND (quantidade_restante <> 'NaN'::numeric))),
    CONSTRAINT lote_estoque_tipo_entrada_check CHECK (((tipo_entrada)::text = 'ENTRADA'::text)),
    CONSTRAINT lote_estoque_valor_restante_check CHECK (((valor_restante >= (0)::numeric) AND (valor_restante < 'Infinity'::numeric) AND (scale(valor_restante) <= 2)))
);

--
-- Name: modelo_conta_contabil; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE modelo_conta_contabil (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    modelo_versao integer NOT NULL,
    conta_pai_id uuid,
    codigo character varying(30) NOT NULL,
    nome character varying(200) NOT NULL,
    grupo character varying(20) NOT NULL,
    natureza character varying(10) NOT NULL,
    tipo character varying(12) NOT NULL,
    conta_redutora boolean DEFAULT false NOT NULL,
    conta_reduzida_id uuid,
    classificacao_bp character varying(30),
    classificacao_dre character varying(30),
    CONSTRAINT ck_modelo_conta_classificacao_bp CHECK (((classificacao_bp IS NULL) OR ((classificacao_bp)::text = ANY ((ARRAY['ATIVO_CIRCULANTE'::character varying, 'ATIVO_NAO_CIRCULANTE'::character varying, 'PASSIVO_CIRCULANTE'::character varying, 'PASSIVO_NAO_CIRCULANTE'::character varying, 'PATRIMONIO_LIQUIDO'::character varying])::text[])))),
    CONSTRAINT ck_modelo_conta_classificacao_dre CHECK (((classificacao_dre IS NULL) OR ((classificacao_dre)::text = ANY ((ARRAY['RECEITA_BRUTA'::character varying, 'DEDUCOES_RECEITA'::character varying, 'CUSTOS'::character varying, 'DESPESAS_OPERACIONAIS'::character varying, 'RESULTADO_FINANCEIRO'::character varying, 'OUTRAS_RECEITAS'::character varying, 'OUTRAS_DESPESAS'::character varying, 'TRIBUTOS_SOBRE_RESULTADO'::character varying])::text[])))),
    CONSTRAINT ck_modelo_conta_codigo CHECK ((btrim((codigo)::text) <> ''::text)),
    CONSTRAINT ck_modelo_conta_grupo CHECK (((grupo)::text = ANY ((ARRAY['ATIVO'::character varying, 'PASSIVO'::character varying, 'PATRIMONIO_LIQUIDO'::character varying, 'RECEITA'::character varying, 'CUSTO'::character varying, 'DESPESA'::character varying])::text[]))),
    CONSTRAINT ck_modelo_conta_natureza CHECK (((natureza)::text = ANY ((ARRAY['DEVEDORA'::character varying, 'CREDORA'::character varying])::text[]))),
    CONSTRAINT ck_modelo_conta_nome CHECK ((btrim((nome)::text) <> ''::text)),
    CONSTRAINT ck_modelo_conta_redutora CHECK ((((conta_redutora = false) AND (conta_reduzida_id IS NULL)) OR ((conta_redutora = true) AND (conta_reduzida_id IS NOT NULL)))),
    CONSTRAINT ck_modelo_conta_tipo CHECK (((tipo)::text = ANY ((ARRAY['SINTETICA'::character varying, 'ANALITICA'::character varying])::text[])))
);

--
-- Name: modelo_plano_contas; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE modelo_plano_contas (
    versao integer NOT NULL,
    descricao character varying(200) NOT NULL,
    ativo boolean DEFAULT true NOT NULL,
    criado_em timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    CONSTRAINT ck_modelo_plano_descricao CHECK ((btrim((descricao)::text) <> ''::text)),
    CONSTRAINT ck_modelo_plano_versao CHECK ((versao > 0))
);

--
-- Name: movimento_estoque; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE movimento_estoque (
    id uuid NOT NULL,
    ordem bigint NOT NULL,
    empresa_id uuid NOT NULL,
    produto_id uuid NOT NULL,
    exercicio_id uuid NOT NULL,
    periodo_id uuid NOT NULL,
    usuario_id uuid NOT NULL,
    data date NOT NULL,
    tipo character varying(7) NOT NULL,
    quantidade numeric(19,6) NOT NULL,
    valor_total numeric NOT NULL,
    lancamento_id uuid,
    CONSTRAINT movimento_estoque_check CHECK ((((tipo)::text <> 'ENTRADA'::text) OR (valor_total > (0)::numeric))),
    CONSTRAINT movimento_estoque_quantidade_check CHECK (((quantidade > (0)::numeric) AND (quantidade <> 'NaN'::numeric))),
    CONSTRAINT movimento_estoque_tipo_check CHECK (((tipo)::text = ANY ((ARRAY['ENTRADA'::character varying, 'SAIDA'::character varying])::text[]))),
    CONSTRAINT movimento_estoque_valor_total_check CHECK (((valor_total >= (0)::numeric) AND (valor_total < 'Infinity'::numeric) AND (scale(valor_total) <= 2)))
);

--
-- Name: movimento_estoque_ordem_seq; Type: SEQUENCE; Schema: public; Owner: -
--

ALTER TABLE movimento_estoque ALTER COLUMN ordem ADD GENERATED ALWAYS AS IDENTITY (
    SEQUENCE NAME movimento_estoque_ordem_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);

--
-- Name: operacao_lancamento; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE operacao_lancamento (
    empresa_id uuid NOT NULL,
    operacao_id uuid NOT NULL,
    conteudo_sha256 character varying(64) NOT NULL,
    lancamento_id uuid NOT NULL,
    criado_em timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL
);

--
-- Name: partida_contabil; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE partida_contabil (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    lancamento_id uuid NOT NULL,
    plano_contas_id uuid NOT NULL,
    conta_contabil_id uuid NOT NULL,
    tipo character varying(8) NOT NULL,
    valor numeric(19,2) NOT NULL,
    historico text,
    CONSTRAINT ck_partida_historico_nao_vazio CHECK (((historico IS NULL) OR (length(btrim(historico)) > 0))),
    CONSTRAINT ck_partida_tipo CHECK (((tipo)::text = ANY ((ARRAY['DEBITO'::character varying, 'CREDITO'::character varying])::text[]))),
    CONSTRAINT ck_partida_valor_positivo CHECK ((valor > (0)::numeric))
);

--
-- Name: TABLE partida_contabil; Type: COMMENT; Schema: public; Owner: -
--

COMMENT ON TABLE partida_contabil IS 'Partidas de débito e crédito. A confirmação exige ao menos duas partidas e igualdade entre débitos e créditos.';

--
-- Name: periodo_contabil; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE periodo_contabil (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    exercicio_id uuid NOT NULL,
    empresa_id uuid NOT NULL,
    ano smallint NOT NULL,
    mes smallint NOT NULL,
    data_inicio date NOT NULL,
    data_fim date NOT NULL,
    status character varying(12) DEFAULT 'ABERTO'::character varying NOT NULL,
    criado_em timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    CONSTRAINT ck_periodo_ano CHECK (((ano >= 1900) AND (ano <= 9999))),
    CONSTRAINT ck_periodo_datas CHECK (((data_inicio = make_date((ano)::integer, (mes)::integer, 1)) AND (data_fim = (((make_date((ano)::integer, (mes)::integer, 1) + '1 mon'::interval) - '1 day'::interval))::date))),
    CONSTRAINT ck_periodo_mes CHECK (((mes >= 1) AND (mes <= 12))),
    CONSTRAINT ck_periodo_status CHECK (((status)::text = ANY ((ARRAY['ABERTO'::character varying, 'ENCERRADO'::character varying])::text[])))
);

--
-- Name: plano_contas; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE plano_contas (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    empresa_id uuid NOT NULL,
    modelo_versao integer NOT NULL,
    criado_em timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL
);

--
-- Name: produto_estoque; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE produto_estoque (
    id uuid NOT NULL,
    empresa_id uuid NOT NULL,
    codigo character varying(50) NOT NULL,
    descricao character varying(200) NOT NULL,
    unidade character varying(16) NOT NULL,
    ativo boolean NOT NULL,
    CONSTRAINT produto_estoque_codigo_check CHECK ((btrim((codigo)::text) <> ''::text)),
    CONSTRAINT produto_estoque_descricao_check CHECK ((btrim((descricao)::text) <> ''::text)),
    CONSTRAINT produto_estoque_unidade_check CHECK ((btrim((unidade)::text) <> ''::text))
);

--
-- Name: sequencia_lancamento; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE sequencia_lancamento (
    empresa_id uuid NOT NULL,
    exercicio_id uuid NOT NULL,
    ultimo_numero bigint DEFAULT 0 NOT NULL,
    CONSTRAINT ck_sequencia_lancamento_numero CHECK ((ultimo_numero >= 0))
);

--
-- Name: TABLE sequencia_lancamento; Type: COMMENT; Schema: public; Owner: -
--

COMMENT ON TABLE sequencia_lancamento IS 'Contador de numeração sequencial por empresa e exercício, incrementado de forma transacional na confirmação.';

--
-- Name: usuario; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE usuario (
    id uuid DEFAULT gen_random_uuid() NOT NULL,
    nome character varying(150) NOT NULL,
    email character varying(254) NOT NULL,
    senha_hash character varying(255) NOT NULL,
    ativo boolean DEFAULT true NOT NULL,
    criado_em timestamp with time zone DEFAULT CURRENT_TIMESTAMP NOT NULL,
    CONSTRAINT ck_usuario_email CHECK ((btrim((email)::text) <> ''::text)),
    CONSTRAINT ck_usuario_nome CHECK ((btrim((nome)::text) <> ''::text)),
    CONSTRAINT ck_usuario_senha_hash CHECK ((btrim((senha_hash)::text) <> ''::text))
);

--
--

-- ===== Dados obrigatórios: modelo padrão do plano de contas =====
--
--

--
-- Data for Name: modelo_plano_contas; Type: TABLE DATA; Schema: public; Owner: -
--

INSERT INTO modelo_plano_contas (versao, descricao, ativo, criado_em) VALUES (1, 'Plano de contas padrão - versão 1', true, '2026-12-10 01:36:59.301742-03');

--
-- Data for Name: modelo_conta_contabil; Type: TABLE DATA; Schema: public; Owner: -
--

INSERT INTO modelo_conta_contabil (id, modelo_versao, conta_pai_id, codigo, nome, grupo, natureza, tipo, conta_redutora, conta_reduzida_id, classificacao_bp, classificacao_dre) VALUES ('a924582c-31d5-4288-9590-3e836b573b65', 1, NULL, '1', 'ATIVO', 'ATIVO', 'DEVEDORA', 'SINTETICA', false, NULL, NULL, NULL);
INSERT INTO modelo_conta_contabil (id, modelo_versao, conta_pai_id, codigo, nome, grupo, natureza, tipo, conta_redutora, conta_reduzida_id, classificacao_bp, classificacao_dre) VALUES ('14c80505-0878-4a38-a6c7-e620dc643784', 1, NULL, '2', 'PASSIVO', 'PASSIVO', 'CREDORA', 'SINTETICA', false, NULL, NULL, NULL);
INSERT INTO modelo_conta_contabil (id, modelo_versao, conta_pai_id, codigo, nome, grupo, natureza, tipo, conta_redutora, conta_reduzida_id, classificacao_bp, classificacao_dre) VALUES ('c0961577-7ab4-434f-8c0c-b68905af18b1', 1, NULL, '3', 'PATRIMÔNIO LÍQUIDO', 'PATRIMONIO_LIQUIDO', 'CREDORA', 'SINTETICA', false, NULL, NULL, NULL);
INSERT INTO modelo_conta_contabil (id, modelo_versao, conta_pai_id, codigo, nome, grupo, natureza, tipo, conta_redutora, conta_reduzida_id, classificacao_bp, classificacao_dre) VALUES ('b30995f5-324e-466c-baea-f0c6b91bd862', 1, NULL, '4', 'RECEITAS', 'RECEITA', 'CREDORA', 'SINTETICA', false, NULL, NULL, NULL);
INSERT INTO modelo_conta_contabil (id, modelo_versao, conta_pai_id, codigo, nome, grupo, natureza, tipo, conta_redutora, conta_reduzida_id, classificacao_bp, classificacao_dre) VALUES ('b48376c1-e6eb-412d-84cc-1bc8ae590cb5', 1, NULL, '5', 'CUSTOS', 'CUSTO', 'DEVEDORA', 'SINTETICA', false, NULL, NULL, NULL);
INSERT INTO modelo_conta_contabil (id, modelo_versao, conta_pai_id, codigo, nome, grupo, natureza, tipo, conta_redutora, conta_reduzida_id, classificacao_bp, classificacao_dre) VALUES ('3c921bec-56f5-4338-9eae-507550c0797a', 1, NULL, '6', 'DESPESAS', 'DESPESA', 'DEVEDORA', 'SINTETICA', false, NULL, NULL, NULL);
INSERT INTO modelo_conta_contabil (id, modelo_versao, conta_pai_id, codigo, nome, grupo, natureza, tipo, conta_redutora, conta_reduzida_id, classificacao_bp, classificacao_dre) VALUES ('3c5375ae-6035-41c7-9801-507aad268121', 1, 'a924582c-31d5-4288-9590-3e836b573b65', '1.1', 'Ativo Circulante', 'ATIVO', 'DEVEDORA', 'SINTETICA', false, NULL, 'ATIVO_CIRCULANTE', NULL);
INSERT INTO modelo_conta_contabil (id, modelo_versao, conta_pai_id, codigo, nome, grupo, natureza, tipo, conta_redutora, conta_reduzida_id, classificacao_bp, classificacao_dre) VALUES ('adb1ccea-d0f8-44cb-8ed9-0c44f9ca705e', 1, '3c5375ae-6035-41c7-9801-507aad268121', '1.1.01', 'Disponibilidades', 'ATIVO', 'DEVEDORA', 'SINTETICA', false, NULL, 'ATIVO_CIRCULANTE', NULL);
INSERT INTO modelo_conta_contabil (id, modelo_versao, conta_pai_id, codigo, nome, grupo, natureza, tipo, conta_redutora, conta_reduzida_id, classificacao_bp, classificacao_dre) VALUES ('be41a8c4-5ada-4a65-ab02-3a6c9cd51788', 1, 'adb1ccea-d0f8-44cb-8ed9-0c44f9ca705e', '1.1.01.001', 'Caixa Geral', 'ATIVO', 'DEVEDORA', 'ANALITICA', false, NULL, 'ATIVO_CIRCULANTE', NULL);
INSERT INTO modelo_conta_contabil (id, modelo_versao, conta_pai_id, codigo, nome, grupo, natureza, tipo, conta_redutora, conta_reduzida_id, classificacao_bp, classificacao_dre) VALUES ('aa820bf9-7d72-4901-ae67-352f0ffb6350', 1, 'adb1ccea-d0f8-44cb-8ed9-0c44f9ca705e', '1.1.01.002', 'Bancos Conta Movimento', 'ATIVO', 'DEVEDORA', 'ANALITICA', false, NULL, 'ATIVO_CIRCULANTE', NULL);
INSERT INTO modelo_conta_contabil (id, modelo_versao, conta_pai_id, codigo, nome, grupo, natureza, tipo, conta_redutora, conta_reduzida_id, classificacao_bp, classificacao_dre) VALUES ('172e689c-e24d-4299-a54f-b9c86ddb4b30', 1, 'adb1ccea-d0f8-44cb-8ed9-0c44f9ca705e', '1.1.01.003', 'Aplicações Financeiras de Curto Prazo', 'ATIVO', 'DEVEDORA', 'ANALITICA', false, NULL, 'ATIVO_CIRCULANTE', NULL);
INSERT INTO modelo_conta_contabil (id, modelo_versao, conta_pai_id, codigo, nome, grupo, natureza, tipo, conta_redutora, conta_reduzida_id, classificacao_bp, classificacao_dre) VALUES ('4614bce9-e286-4ada-93dd-9a8db6313f30', 1, '3c5375ae-6035-41c7-9801-507aad268121', '1.1.02', 'Contas a Receber', 'ATIVO', 'DEVEDORA', 'SINTETICA', false, NULL, 'ATIVO_CIRCULANTE', NULL);
INSERT INTO modelo_conta_contabil (id, modelo_versao, conta_pai_id, codigo, nome, grupo, natureza, tipo, conta_redutora, conta_reduzida_id, classificacao_bp, classificacao_dre) VALUES ('27bd7d95-eaac-4dcd-b05c-428d91b70ad5', 1, '4614bce9-e286-4ada-93dd-9a8db6313f30', '1.1.02.001', 'Clientes', 'ATIVO', 'DEVEDORA', 'ANALITICA', false, NULL, 'ATIVO_CIRCULANTE', NULL);
INSERT INTO modelo_conta_contabil (id, modelo_versao, conta_pai_id, codigo, nome, grupo, natureza, tipo, conta_redutora, conta_reduzida_id, classificacao_bp, classificacao_dre) VALUES ('652e2d21-f722-4f4d-95de-e435c5cd8151', 1, '4614bce9-e286-4ada-93dd-9a8db6313f30', '1.1.02.002', 'Títulos a Receber', 'ATIVO', 'DEVEDORA', 'ANALITICA', false, NULL, 'ATIVO_CIRCULANTE', NULL);
INSERT INTO modelo_conta_contabil (id, modelo_versao, conta_pai_id, codigo, nome, grupo, natureza, tipo, conta_redutora, conta_reduzida_id, classificacao_bp, classificacao_dre) VALUES ('4071d2ad-4b01-4327-8fe6-74786ebff9a0', 1, '3c5375ae-6035-41c7-9801-507aad268121', '1.1.03', 'Estoques', 'ATIVO', 'DEVEDORA', 'SINTETICA', false, NULL, 'ATIVO_CIRCULANTE', NULL);
INSERT INTO modelo_conta_contabil (id, modelo_versao, conta_pai_id, codigo, nome, grupo, natureza, tipo, conta_redutora, conta_reduzida_id, classificacao_bp, classificacao_dre) VALUES ('06b2a8e2-854d-4ec4-aade-cc6c55e88185', 1, '4071d2ad-4b01-4327-8fe6-74786ebff9a0', '1.1.03.001', 'Mercadorias para Revenda', 'ATIVO', 'DEVEDORA', 'ANALITICA', false, NULL, 'ATIVO_CIRCULANTE', NULL);
INSERT INTO modelo_conta_contabil (id, modelo_versao, conta_pai_id, codigo, nome, grupo, natureza, tipo, conta_redutora, conta_reduzida_id, classificacao_bp, classificacao_dre) VALUES ('25503808-3f5a-4011-806b-5791e7f27b0d', 1, '4071d2ad-4b01-4327-8fe6-74786ebff9a0', '1.1.03.002', 'Produtos Acabados', 'ATIVO', 'DEVEDORA', 'ANALITICA', false, NULL, 'ATIVO_CIRCULANTE', NULL);
INSERT INTO modelo_conta_contabil (id, modelo_versao, conta_pai_id, codigo, nome, grupo, natureza, tipo, conta_redutora, conta_reduzida_id, classificacao_bp, classificacao_dre) VALUES ('18adc4c4-0e6b-4e9b-9890-a417830605ff', 1, '4071d2ad-4b01-4327-8fe6-74786ebff9a0', '1.1.03.003', 'Produtos em Elaboração', 'ATIVO', 'DEVEDORA', 'ANALITICA', false, NULL, 'ATIVO_CIRCULANTE', NULL);
INSERT INTO modelo_conta_contabil (id, modelo_versao, conta_pai_id, codigo, nome, grupo, natureza, tipo, conta_redutora, conta_reduzida_id, classificacao_bp, classificacao_dre) VALUES ('cb5f7c74-41e2-4a8e-95e0-39188ae8455b', 1, '4071d2ad-4b01-4327-8fe6-74786ebff9a0', '1.1.03.004', 'Matérias-Primas', 'ATIVO', 'DEVEDORA', 'ANALITICA', false, NULL, 'ATIVO_CIRCULANTE', NULL);
INSERT INTO modelo_conta_contabil (id, modelo_versao, conta_pai_id, codigo, nome, grupo, natureza, tipo, conta_redutora, conta_reduzida_id, classificacao_bp, classificacao_dre) VALUES ('3196238b-ecf4-471d-b974-994bbb637ad9', 1, '4071d2ad-4b01-4327-8fe6-74786ebff9a0', '1.1.03.005', 'Materiais Secundários e de Consumo', 'ATIVO', 'DEVEDORA', 'ANALITICA', false, NULL, 'ATIVO_CIRCULANTE', NULL);
INSERT INTO modelo_conta_contabil (id, modelo_versao, conta_pai_id, codigo, nome, grupo, natureza, tipo, conta_redutora, conta_reduzida_id, classificacao_bp, classificacao_dre) VALUES ('6d5bdbe0-e87f-4fae-bff3-3effb9bcc8b4', 1, '3c5375ae-6035-41c7-9801-507aad268121', '1.1.04', 'Tributos a Recuperar', 'ATIVO', 'DEVEDORA', 'SINTETICA', false, NULL, 'ATIVO_CIRCULANTE', NULL);
INSERT INTO modelo_conta_contabil (id, modelo_versao, conta_pai_id, codigo, nome, grupo, natureza, tipo, conta_redutora, conta_reduzida_id, classificacao_bp, classificacao_dre) VALUES ('7f32c7a6-b971-4ccb-88d7-fb0bb2fdb91e', 1, '6d5bdbe0-e87f-4fae-bff3-3effb9bcc8b4', '1.1.04.001', 'ICMS a Recuperar', 'ATIVO', 'DEVEDORA', 'ANALITICA', false, NULL, 'ATIVO_CIRCULANTE', NULL);
INSERT INTO modelo_conta_contabil (id, modelo_versao, conta_pai_id, codigo, nome, grupo, natureza, tipo, conta_redutora, conta_reduzida_id, classificacao_bp, classificacao_dre) VALUES ('af1b1ea4-5fd1-4137-979d-6e5f06602ad5', 1, '6d5bdbe0-e87f-4fae-bff3-3effb9bcc8b4', '1.1.04.002', 'IPI a Recuperar', 'ATIVO', 'DEVEDORA', 'ANALITICA', false, NULL, 'ATIVO_CIRCULANTE', NULL);
INSERT INTO modelo_conta_contabil (id, modelo_versao, conta_pai_id, codigo, nome, grupo, natureza, tipo, conta_redutora, conta_reduzida_id, classificacao_bp, classificacao_dre) VALUES ('6a7dada3-2024-4141-a0c4-85a7bfa33cba', 1, '6d5bdbe0-e87f-4fae-bff3-3effb9bcc8b4', '1.1.04.003', 'PIS a Recuperar', 'ATIVO', 'DEVEDORA', 'ANALITICA', false, NULL, 'ATIVO_CIRCULANTE', NULL);
INSERT INTO modelo_conta_contabil (id, modelo_versao, conta_pai_id, codigo, nome, grupo, natureza, tipo, conta_redutora, conta_reduzida_id, classificacao_bp, classificacao_dre) VALUES ('d3ac4fab-902b-4918-8760-019d34cb0a5f', 1, '6d5bdbe0-e87f-4fae-bff3-3effb9bcc8b4', '1.1.04.004', 'COFINS a Recuperar', 'ATIVO', 'DEVEDORA', 'ANALITICA', false, NULL, 'ATIVO_CIRCULANTE', NULL);
INSERT INTO modelo_conta_contabil (id, modelo_versao, conta_pai_id, codigo, nome, grupo, natureza, tipo, conta_redutora, conta_reduzida_id, classificacao_bp, classificacao_dre) VALUES ('e7954a96-adc3-4ac1-ad1f-94510e5d5ca9', 1, '6d5bdbe0-e87f-4fae-bff3-3effb9bcc8b4', '1.1.04.005', 'ISS a Recuperar', 'ATIVO', 'DEVEDORA', 'ANALITICA', false, NULL, 'ATIVO_CIRCULANTE', NULL);
INSERT INTO modelo_conta_contabil (id, modelo_versao, conta_pai_id, codigo, nome, grupo, natureza, tipo, conta_redutora, conta_reduzida_id, classificacao_bp, classificacao_dre) VALUES ('b2fad730-96ee-4465-9aa4-9cf50a75c1ad', 1, '3c5375ae-6035-41c7-9801-507aad268121', '1.1.05', 'Adiantamentos e Despesas Antecipadas', 'ATIVO', 'DEVEDORA', 'SINTETICA', false, NULL, 'ATIVO_CIRCULANTE', NULL);
INSERT INTO modelo_conta_contabil (id, modelo_versao, conta_pai_id, codigo, nome, grupo, natureza, tipo, conta_redutora, conta_reduzida_id, classificacao_bp, classificacao_dre) VALUES ('6f4cb952-7989-443c-ae4b-5550770a38be', 1, 'b2fad730-96ee-4465-9aa4-9cf50a75c1ad', '1.1.05.001', 'Adiantamentos a Fornecedores', 'ATIVO', 'DEVEDORA', 'ANALITICA', false, NULL, 'ATIVO_CIRCULANTE', NULL);
INSERT INTO modelo_conta_contabil (id, modelo_versao, conta_pai_id, codigo, nome, grupo, natureza, tipo, conta_redutora, conta_reduzida_id, classificacao_bp, classificacao_dre) VALUES ('3d77cf37-0d38-425b-ba65-1bcd38a9c1c6', 1, 'b2fad730-96ee-4465-9aa4-9cf50a75c1ad', '1.1.05.002', 'Adiantamentos a Empregados', 'ATIVO', 'DEVEDORA', 'ANALITICA', false, NULL, 'ATIVO_CIRCULANTE', NULL);
INSERT INTO modelo_conta_contabil (id, modelo_versao, conta_pai_id, codigo, nome, grupo, natureza, tipo, conta_redutora, conta_reduzida_id, classificacao_bp, classificacao_dre) VALUES ('5d607328-2394-4367-b130-886bd7d02249', 1, 'b2fad730-96ee-4465-9aa4-9cf50a75c1ad', '1.1.05.003', 'Despesas Antecipadas', 'ATIVO', 'DEVEDORA', 'ANALITICA', false, NULL, 'ATIVO_CIRCULANTE', NULL);
INSERT INTO modelo_conta_contabil (id, modelo_versao, conta_pai_id, codigo, nome, grupo, natureza, tipo, conta_redutora, conta_reduzida_id, classificacao_bp, classificacao_dre) VALUES ('4e75cc69-4441-4e1e-aa07-cd5f29252dc3', 1, 'a924582c-31d5-4288-9590-3e836b573b65', '1.2', 'Ativo Não Circulante', 'ATIVO', 'DEVEDORA', 'SINTETICA', false, NULL, 'ATIVO_NAO_CIRCULANTE', NULL);
INSERT INTO modelo_conta_contabil (id, modelo_versao, conta_pai_id, codigo, nome, grupo, natureza, tipo, conta_redutora, conta_reduzida_id, classificacao_bp, classificacao_dre) VALUES ('556e8f70-3281-48d1-81fb-d94ee9968080', 1, '4e75cc69-4441-4e1e-aa07-cd5f29252dc3', '1.2.01', 'Realizável a Longo Prazo', 'ATIVO', 'DEVEDORA', 'SINTETICA', false, NULL, 'ATIVO_NAO_CIRCULANTE', NULL);
INSERT INTO modelo_conta_contabil (id, modelo_versao, conta_pai_id, codigo, nome, grupo, natureza, tipo, conta_redutora, conta_reduzida_id, classificacao_bp, classificacao_dre) VALUES ('9944625f-1a20-4874-93c7-8fcf7048b18a', 1, '556e8f70-3281-48d1-81fb-d94ee9968080', '1.2.01.001', 'Depósitos Judiciais de Longo Prazo', 'ATIVO', 'DEVEDORA', 'ANALITICA', false, NULL, 'ATIVO_NAO_CIRCULANTE', NULL);
INSERT INTO modelo_conta_contabil (id, modelo_versao, conta_pai_id, codigo, nome, grupo, natureza, tipo, conta_redutora, conta_reduzida_id, classificacao_bp, classificacao_dre) VALUES ('a14b5dba-6c4d-4f44-94a7-74f38989bd7b', 1, '556e8f70-3281-48d1-81fb-d94ee9968080', '1.2.01.002', 'Créditos de Longo Prazo', 'ATIVO', 'DEVEDORA', 'ANALITICA', false, NULL, 'ATIVO_NAO_CIRCULANTE', NULL);
INSERT INTO modelo_conta_contabil (id, modelo_versao, conta_pai_id, codigo, nome, grupo, natureza, tipo, conta_redutora, conta_reduzida_id, classificacao_bp, classificacao_dre) VALUES ('aa0e7d69-100c-4fea-93fe-fea2619c9118', 1, '4e75cc69-4441-4e1e-aa07-cd5f29252dc3', '1.2.02', 'Investimentos', 'ATIVO', 'DEVEDORA', 'SINTETICA', false, NULL, 'ATIVO_NAO_CIRCULANTE', NULL);
INSERT INTO modelo_conta_contabil (id, modelo_versao, conta_pai_id, codigo, nome, grupo, natureza, tipo, conta_redutora, conta_reduzida_id, classificacao_bp, classificacao_dre) VALUES ('07078cd7-c849-4978-917b-9759d4240a9f', 1, 'aa0e7d69-100c-4fea-93fe-fea2619c9118', '1.2.02.001', 'Participações Societárias', 'ATIVO', 'DEVEDORA', 'ANALITICA', false, NULL, 'ATIVO_NAO_CIRCULANTE', NULL);
INSERT INTO modelo_conta_contabil (id, modelo_versao, conta_pai_id, codigo, nome, grupo, natureza, tipo, conta_redutora, conta_reduzida_id, classificacao_bp, classificacao_dre) VALUES ('5cbd2acf-0cd4-4679-9089-2e48fa090968', 1, '4e75cc69-4441-4e1e-aa07-cd5f29252dc3', '1.2.03', 'Imobilizado', 'ATIVO', 'DEVEDORA', 'SINTETICA', false, NULL, 'ATIVO_NAO_CIRCULANTE', NULL);
INSERT INTO modelo_conta_contabil (id, modelo_versao, conta_pai_id, codigo, nome, grupo, natureza, tipo, conta_redutora, conta_reduzida_id, classificacao_bp, classificacao_dre) VALUES ('02a0668b-14ef-4f78-8bad-4e9b1980d033', 1, '5cbd2acf-0cd4-4679-9089-2e48fa090968', '1.2.03.001', 'Terrenos', 'ATIVO', 'DEVEDORA', 'ANALITICA', false, NULL, 'ATIVO_NAO_CIRCULANTE', NULL);
INSERT INTO modelo_conta_contabil (id, modelo_versao, conta_pai_id, codigo, nome, grupo, natureza, tipo, conta_redutora, conta_reduzida_id, classificacao_bp, classificacao_dre) VALUES ('548835ca-2de7-4bad-b5a3-ad190889d95a', 1, '5cbd2acf-0cd4-4679-9089-2e48fa090968', '1.2.03.002', 'Edificações', 'ATIVO', 'DEVEDORA', 'ANALITICA', false, NULL, 'ATIVO_NAO_CIRCULANTE', NULL);
INSERT INTO modelo_conta_contabil (id, modelo_versao, conta_pai_id, codigo, nome, grupo, natureza, tipo, conta_redutora, conta_reduzida_id, classificacao_bp, classificacao_dre) VALUES ('650e451b-1764-47ed-9efc-ac07a4f4b18d', 1, '5cbd2acf-0cd4-4679-9089-2e48fa090968', '1.2.03.003', 'Máquinas e Equipamentos', 'ATIVO', 'DEVEDORA', 'ANALITICA', false, NULL, 'ATIVO_NAO_CIRCULANTE', NULL);
INSERT INTO modelo_conta_contabil (id, modelo_versao, conta_pai_id, codigo, nome, grupo, natureza, tipo, conta_redutora, conta_reduzida_id, classificacao_bp, classificacao_dre) VALUES ('716d124f-bea1-4d9d-89f0-e76164af9284', 1, '5cbd2acf-0cd4-4679-9089-2e48fa090968', '1.2.03.004', 'Móveis e Utensílios', 'ATIVO', 'DEVEDORA', 'ANALITICA', false, NULL, 'ATIVO_NAO_CIRCULANTE', NULL);
INSERT INTO modelo_conta_contabil (id, modelo_versao, conta_pai_id, codigo, nome, grupo, natureza, tipo, conta_redutora, conta_reduzida_id, classificacao_bp, classificacao_dre) VALUES ('332d9891-2a00-46a8-ac77-4a2b26766064', 1, '5cbd2acf-0cd4-4679-9089-2e48fa090968', '1.2.03.005', 'Veículos', 'ATIVO', 'DEVEDORA', 'ANALITICA', false, NULL, 'ATIVO_NAO_CIRCULANTE', NULL);
INSERT INTO modelo_conta_contabil (id, modelo_versao, conta_pai_id, codigo, nome, grupo, natureza, tipo, conta_redutora, conta_reduzida_id, classificacao_bp, classificacao_dre) VALUES ('837bd39b-1b3c-49d7-bf15-8acc2fb48a07', 1, '5cbd2acf-0cd4-4679-9089-2e48fa090968', '1.2.03.006', 'Equipamentos de Informática', 'ATIVO', 'DEVEDORA', 'ANALITICA', false, NULL, 'ATIVO_NAO_CIRCULANTE', NULL);
INSERT INTO modelo_conta_contabil (id, modelo_versao, conta_pai_id, codigo, nome, grupo, natureza, tipo, conta_redutora, conta_reduzida_id, classificacao_bp, classificacao_dre) VALUES ('954d8873-0442-426e-839f-e714ef74f7a8', 1, '5cbd2acf-0cd4-4679-9089-2e48fa090968', '1.2.03.007', 'Instalações', 'ATIVO', 'DEVEDORA', 'ANALITICA', false, NULL, 'ATIVO_NAO_CIRCULANTE', NULL);
INSERT INTO modelo_conta_contabil (id, modelo_versao, conta_pai_id, codigo, nome, grupo, natureza, tipo, conta_redutora, conta_reduzida_id, classificacao_bp, classificacao_dre) VALUES ('d74dd35d-d484-4397-9ed8-38959faf9a96', 1, '4e75cc69-4441-4e1e-aa07-cd5f29252dc3', '1.2.04', 'Intangível', 'ATIVO', 'DEVEDORA', 'SINTETICA', false, NULL, 'ATIVO_NAO_CIRCULANTE', NULL);
INSERT INTO modelo_conta_contabil (id, modelo_versao, conta_pai_id, codigo, nome, grupo, natureza, tipo, conta_redutora, conta_reduzida_id, classificacao_bp, classificacao_dre) VALUES ('fb6d1b00-dbcc-4d65-b08c-19b4aad2131a', 1, 'd74dd35d-d484-4397-9ed8-38959faf9a96', '1.2.04.001', 'Softwares', 'ATIVO', 'DEVEDORA', 'ANALITICA', false, NULL, 'ATIVO_NAO_CIRCULANTE', NULL);
INSERT INTO modelo_conta_contabil (id, modelo_versao, conta_pai_id, codigo, nome, grupo, natureza, tipo, conta_redutora, conta_reduzida_id, classificacao_bp, classificacao_dre) VALUES ('d30413ad-9370-4a8b-a8da-3f2840f00192', 1, 'd74dd35d-d484-4397-9ed8-38959faf9a96', '1.2.04.002', 'Marcas, Patentes e Direitos', 'ATIVO', 'DEVEDORA', 'ANALITICA', false, NULL, 'ATIVO_NAO_CIRCULANTE', NULL);
INSERT INTO modelo_conta_contabil (id, modelo_versao, conta_pai_id, codigo, nome, grupo, natureza, tipo, conta_redutora, conta_reduzida_id, classificacao_bp, classificacao_dre) VALUES ('dbc7eab4-5edd-4de5-b037-83b4fd00bcb1', 1, '14c80505-0878-4a38-a6c7-e620dc643784', '2.1', 'Passivo Circulante', 'PASSIVO', 'CREDORA', 'SINTETICA', false, NULL, 'PASSIVO_CIRCULANTE', NULL);
INSERT INTO modelo_conta_contabil (id, modelo_versao, conta_pai_id, codigo, nome, grupo, natureza, tipo, conta_redutora, conta_reduzida_id, classificacao_bp, classificacao_dre) VALUES ('81f77da4-7ee0-4d9d-a493-105677094b0e', 1, 'dbc7eab4-5edd-4de5-b037-83b4fd00bcb1', '2.1.01', 'Fornecedores', 'PASSIVO', 'CREDORA', 'SINTETICA', false, NULL, 'PASSIVO_CIRCULANTE', NULL);
INSERT INTO modelo_conta_contabil (id, modelo_versao, conta_pai_id, codigo, nome, grupo, natureza, tipo, conta_redutora, conta_reduzida_id, classificacao_bp, classificacao_dre) VALUES ('8d5c443a-6939-4f91-93be-2ab08800e56a', 1, '81f77da4-7ee0-4d9d-a493-105677094b0e', '2.1.01.001', 'Fornecedores Nacionais', 'PASSIVO', 'CREDORA', 'ANALITICA', false, NULL, 'PASSIVO_CIRCULANTE', NULL);
INSERT INTO modelo_conta_contabil (id, modelo_versao, conta_pai_id, codigo, nome, grupo, natureza, tipo, conta_redutora, conta_reduzida_id, classificacao_bp, classificacao_dre) VALUES ('4d6d4b3b-51fe-47b9-b047-9942014c2218', 1, 'dbc7eab4-5edd-4de5-b037-83b4fd00bcb1', '2.1.02', 'Obrigações Trabalhistas e Previdenciárias', 'PASSIVO', 'CREDORA', 'SINTETICA', false, NULL, 'PASSIVO_CIRCULANTE', NULL);
INSERT INTO modelo_conta_contabil (id, modelo_versao, conta_pai_id, codigo, nome, grupo, natureza, tipo, conta_redutora, conta_reduzida_id, classificacao_bp, classificacao_dre) VALUES ('72c122ed-39b4-4ca6-b282-93afb308f4cc', 1, '4d6d4b3b-51fe-47b9-b047-9942014c2218', '2.1.02.001', 'Salários a Pagar', 'PASSIVO', 'CREDORA', 'ANALITICA', false, NULL, 'PASSIVO_CIRCULANTE', NULL);
INSERT INTO modelo_conta_contabil (id, modelo_versao, conta_pai_id, codigo, nome, grupo, natureza, tipo, conta_redutora, conta_reduzida_id, classificacao_bp, classificacao_dre) VALUES ('44135577-c99c-4448-97e6-0bf0c15c2771', 1, '4d6d4b3b-51fe-47b9-b047-9942014c2218', '2.1.02.002', 'INSS a Recolher', 'PASSIVO', 'CREDORA', 'ANALITICA', false, NULL, 'PASSIVO_CIRCULANTE', NULL);
INSERT INTO modelo_conta_contabil (id, modelo_versao, conta_pai_id, codigo, nome, grupo, natureza, tipo, conta_redutora, conta_reduzida_id, classificacao_bp, classificacao_dre) VALUES ('4b883736-e7cb-4348-aafd-f1ff62aa7edd', 1, '4d6d4b3b-51fe-47b9-b047-9942014c2218', '2.1.02.003', 'FGTS a Recolher', 'PASSIVO', 'CREDORA', 'ANALITICA', false, NULL, 'PASSIVO_CIRCULANTE', NULL);
INSERT INTO modelo_conta_contabil (id, modelo_versao, conta_pai_id, codigo, nome, grupo, natureza, tipo, conta_redutora, conta_reduzida_id, classificacao_bp, classificacao_dre) VALUES ('e577ab94-843f-4da5-80ff-f5f31e5a8e74', 1, 'dbc7eab4-5edd-4de5-b037-83b4fd00bcb1', '2.1.03', 'Obrigações Tributárias', 'PASSIVO', 'CREDORA', 'SINTETICA', false, NULL, 'PASSIVO_CIRCULANTE', NULL);
INSERT INTO modelo_conta_contabil (id, modelo_versao, conta_pai_id, codigo, nome, grupo, natureza, tipo, conta_redutora, conta_reduzida_id, classificacao_bp, classificacao_dre) VALUES ('5b99d8be-680f-4199-b124-16466801bc4b', 1, 'e577ab94-843f-4da5-80ff-f5f31e5a8e74', '2.1.03.001', 'ICMS a Recolher', 'PASSIVO', 'CREDORA', 'ANALITICA', false, NULL, 'PASSIVO_CIRCULANTE', NULL);
INSERT INTO modelo_conta_contabil (id, modelo_versao, conta_pai_id, codigo, nome, grupo, natureza, tipo, conta_redutora, conta_reduzida_id, classificacao_bp, classificacao_dre) VALUES ('391509cd-4759-44df-8455-430f1dbeabe6', 1, 'e577ab94-843f-4da5-80ff-f5f31e5a8e74', '2.1.03.002', 'ISS a Recolher', 'PASSIVO', 'CREDORA', 'ANALITICA', false, NULL, 'PASSIVO_CIRCULANTE', NULL);
INSERT INTO modelo_conta_contabil (id, modelo_versao, conta_pai_id, codigo, nome, grupo, natureza, tipo, conta_redutora, conta_reduzida_id, classificacao_bp, classificacao_dre) VALUES ('50a758ce-07e4-4bc2-81f6-bfb317302a36', 1, 'e577ab94-843f-4da5-80ff-f5f31e5a8e74', '2.1.03.003', 'PIS a Recolher', 'PASSIVO', 'CREDORA', 'ANALITICA', false, NULL, 'PASSIVO_CIRCULANTE', NULL);
INSERT INTO modelo_conta_contabil (id, modelo_versao, conta_pai_id, codigo, nome, grupo, natureza, tipo, conta_redutora, conta_reduzida_id, classificacao_bp, classificacao_dre) VALUES ('8f9a17fe-da75-44d5-95ad-9e1581675359', 1, 'e577ab94-843f-4da5-80ff-f5f31e5a8e74', '2.1.03.004', 'COFINS a Recolher', 'PASSIVO', 'CREDORA', 'ANALITICA', false, NULL, 'PASSIVO_CIRCULANTE', NULL);
INSERT INTO modelo_conta_contabil (id, modelo_versao, conta_pai_id, codigo, nome, grupo, natureza, tipo, conta_redutora, conta_reduzida_id, classificacao_bp, classificacao_dre) VALUES ('23f3e6cb-4714-42d2-b83a-fe85a7e574c8', 1, 'e577ab94-843f-4da5-80ff-f5f31e5a8e74', '2.1.03.005', 'IPI a Recolher', 'PASSIVO', 'CREDORA', 'ANALITICA', false, NULL, 'PASSIVO_CIRCULANTE', NULL);
INSERT INTO modelo_conta_contabil (id, modelo_versao, conta_pai_id, codigo, nome, grupo, natureza, tipo, conta_redutora, conta_reduzida_id, classificacao_bp, classificacao_dre) VALUES ('7a384e1a-c7d3-4641-ad0a-7070c3b0295d', 1, 'e577ab94-843f-4da5-80ff-f5f31e5a8e74', '2.1.03.006', 'IRRF a Recolher', 'PASSIVO', 'CREDORA', 'ANALITICA', false, NULL, 'PASSIVO_CIRCULANTE', NULL);
INSERT INTO modelo_conta_contabil (id, modelo_versao, conta_pai_id, codigo, nome, grupo, natureza, tipo, conta_redutora, conta_reduzida_id, classificacao_bp, classificacao_dre) VALUES ('9b8aac12-5780-49a1-8a11-d2d844cb723f', 1, 'dbc7eab4-5edd-4de5-b037-83b4fd00bcb1', '2.1.04', 'Empréstimos e Financiamentos de Curto Prazo', 'PASSIVO', 'CREDORA', 'SINTETICA', false, NULL, 'PASSIVO_CIRCULANTE', NULL);
INSERT INTO modelo_conta_contabil (id, modelo_versao, conta_pai_id, codigo, nome, grupo, natureza, tipo, conta_redutora, conta_reduzida_id, classificacao_bp, classificacao_dre) VALUES ('d501168a-6212-4500-961e-5d83231ff2e9', 1, '9b8aac12-5780-49a1-8a11-d2d844cb723f', '2.1.04.001', 'Empréstimos Bancários de Curto Prazo', 'PASSIVO', 'CREDORA', 'ANALITICA', false, NULL, 'PASSIVO_CIRCULANTE', NULL);
INSERT INTO modelo_conta_contabil (id, modelo_versao, conta_pai_id, codigo, nome, grupo, natureza, tipo, conta_redutora, conta_reduzida_id, classificacao_bp, classificacao_dre) VALUES ('9245ee10-f9ac-4b95-96bc-1637279927e9', 1, 'dbc7eab4-5edd-4de5-b037-83b4fd00bcb1', '2.1.05', 'Outras Obrigações', 'PASSIVO', 'CREDORA', 'SINTETICA', false, NULL, 'PASSIVO_CIRCULANTE', NULL);
INSERT INTO modelo_conta_contabil (id, modelo_versao, conta_pai_id, codigo, nome, grupo, natureza, tipo, conta_redutora, conta_reduzida_id, classificacao_bp, classificacao_dre) VALUES ('219db2d7-d35c-4147-a87e-3560bc69e84d', 1, '9245ee10-f9ac-4b95-96bc-1637279927e9', '2.1.05.001', 'Contas a Pagar', 'PASSIVO', 'CREDORA', 'ANALITICA', false, NULL, 'PASSIVO_CIRCULANTE', NULL);
INSERT INTO modelo_conta_contabil (id, modelo_versao, conta_pai_id, codigo, nome, grupo, natureza, tipo, conta_redutora, conta_reduzida_id, classificacao_bp, classificacao_dre) VALUES ('55462b77-3339-44ec-9d79-61dac48e5911', 1, '9245ee10-f9ac-4b95-96bc-1637279927e9', '2.1.05.002', 'Adiantamentos de Clientes', 'PASSIVO', 'CREDORA', 'ANALITICA', false, NULL, 'PASSIVO_CIRCULANTE', NULL);
INSERT INTO modelo_conta_contabil (id, modelo_versao, conta_pai_id, codigo, nome, grupo, natureza, tipo, conta_redutora, conta_reduzida_id, classificacao_bp, classificacao_dre) VALUES ('f115e98c-8cc8-4fa3-87c4-d68ac7f090d0', 1, '9245ee10-f9ac-4b95-96bc-1637279927e9', '2.1.05.003', 'Dividendos a Pagar', 'PASSIVO', 'CREDORA', 'ANALITICA', false, NULL, 'PASSIVO_CIRCULANTE', NULL);
INSERT INTO modelo_conta_contabil (id, modelo_versao, conta_pai_id, codigo, nome, grupo, natureza, tipo, conta_redutora, conta_reduzida_id, classificacao_bp, classificacao_dre) VALUES ('acca07c3-6485-4f79-80fd-d2ff4f0bcc6e', 1, '14c80505-0878-4a38-a6c7-e620dc643784', '2.2', 'Passivo Não Circulante', 'PASSIVO', 'CREDORA', 'SINTETICA', false, NULL, 'PASSIVO_NAO_CIRCULANTE', NULL);
INSERT INTO modelo_conta_contabil (id, modelo_versao, conta_pai_id, codigo, nome, grupo, natureza, tipo, conta_redutora, conta_reduzida_id, classificacao_bp, classificacao_dre) VALUES ('0a19d33e-3724-4806-9633-d5e0d6b5c0b6', 1, 'acca07c3-6485-4f79-80fd-d2ff4f0bcc6e', '2.2.01', 'Empréstimos e Financiamentos de Longo Prazo', 'PASSIVO', 'CREDORA', 'SINTETICA', false, NULL, 'PASSIVO_NAO_CIRCULANTE', NULL);
INSERT INTO modelo_conta_contabil (id, modelo_versao, conta_pai_id, codigo, nome, grupo, natureza, tipo, conta_redutora, conta_reduzida_id, classificacao_bp, classificacao_dre) VALUES ('c4289c4b-6f5e-4ac9-b3e7-34d01fa29132', 1, '0a19d33e-3724-4806-9633-d5e0d6b5c0b6', '2.2.01.001', 'Empréstimos Bancários de Longo Prazo', 'PASSIVO', 'CREDORA', 'ANALITICA', false, NULL, 'PASSIVO_NAO_CIRCULANTE', NULL);
INSERT INTO modelo_conta_contabil (id, modelo_versao, conta_pai_id, codigo, nome, grupo, natureza, tipo, conta_redutora, conta_reduzida_id, classificacao_bp, classificacao_dre) VALUES ('4a1894da-af73-42df-9e4c-36987dbef337', 1, 'acca07c3-6485-4f79-80fd-d2ff4f0bcc6e', '2.2.02', 'Outras Obrigações de Longo Prazo', 'PASSIVO', 'CREDORA', 'SINTETICA', false, NULL, 'PASSIVO_NAO_CIRCULANTE', NULL);
INSERT INTO modelo_conta_contabil (id, modelo_versao, conta_pai_id, codigo, nome, grupo, natureza, tipo, conta_redutora, conta_reduzida_id, classificacao_bp, classificacao_dre) VALUES ('6b8119de-5d3f-4945-8cf1-e71fbac5a4a6', 1, '4a1894da-af73-42df-9e4c-36987dbef337', '2.2.02.001', 'Fornecedores de Longo Prazo', 'PASSIVO', 'CREDORA', 'ANALITICA', false, NULL, 'PASSIVO_NAO_CIRCULANTE', NULL);
INSERT INTO modelo_conta_contabil (id, modelo_versao, conta_pai_id, codigo, nome, grupo, natureza, tipo, conta_redutora, conta_reduzida_id, classificacao_bp, classificacao_dre) VALUES ('7cd03eca-0d3c-471f-b1a5-13a5dc085bc0', 1, 'c0961577-7ab4-434f-8c0c-b68905af18b1', '3.1', 'Capital Social', 'PATRIMONIO_LIQUIDO', 'CREDORA', 'SINTETICA', false, NULL, 'PATRIMONIO_LIQUIDO', NULL);
INSERT INTO modelo_conta_contabil (id, modelo_versao, conta_pai_id, codigo, nome, grupo, natureza, tipo, conta_redutora, conta_reduzida_id, classificacao_bp, classificacao_dre) VALUES ('103b80fe-0575-4dac-b6f1-b5df7c2822a7', 1, '7cd03eca-0d3c-471f-b1a5-13a5dc085bc0', '3.1.001', 'Capital Social Subscrito', 'PATRIMONIO_LIQUIDO', 'CREDORA', 'ANALITICA', false, NULL, 'PATRIMONIO_LIQUIDO', NULL);
INSERT INTO modelo_conta_contabil (id, modelo_versao, conta_pai_id, codigo, nome, grupo, natureza, tipo, conta_redutora, conta_reduzida_id, classificacao_bp, classificacao_dre) VALUES ('a62c5c8d-224f-41e7-8cfc-77e2558cc59e', 1, 'c0961577-7ab4-434f-8c0c-b68905af18b1', '3.2', 'Reservas', 'PATRIMONIO_LIQUIDO', 'CREDORA', 'SINTETICA', false, NULL, 'PATRIMONIO_LIQUIDO', NULL);
INSERT INTO modelo_conta_contabil (id, modelo_versao, conta_pai_id, codigo, nome, grupo, natureza, tipo, conta_redutora, conta_reduzida_id, classificacao_bp, classificacao_dre) VALUES ('9b3dc8f0-beb9-4668-a7e4-84d9dd6f1cf5', 1, 'a62c5c8d-224f-41e7-8cfc-77e2558cc59e', '3.2.001', 'Reservas de Capital', 'PATRIMONIO_LIQUIDO', 'CREDORA', 'ANALITICA', false, NULL, 'PATRIMONIO_LIQUIDO', NULL);
INSERT INTO modelo_conta_contabil (id, modelo_versao, conta_pai_id, codigo, nome, grupo, natureza, tipo, conta_redutora, conta_reduzida_id, classificacao_bp, classificacao_dre) VALUES ('d026a95f-30c8-4cbd-8b50-8feca9b1e362', 1, 'a62c5c8d-224f-41e7-8cfc-77e2558cc59e', '3.2.002', 'Reserva Legal', 'PATRIMONIO_LIQUIDO', 'CREDORA', 'ANALITICA', false, NULL, 'PATRIMONIO_LIQUIDO', NULL);
INSERT INTO modelo_conta_contabil (id, modelo_versao, conta_pai_id, codigo, nome, grupo, natureza, tipo, conta_redutora, conta_reduzida_id, classificacao_bp, classificacao_dre) VALUES ('a475fd82-c1bf-458c-9c2d-0b2b4b1bd73c', 1, 'a62c5c8d-224f-41e7-8cfc-77e2558cc59e', '3.2.003', 'Reservas Estatutárias e Outras Reservas', 'PATRIMONIO_LIQUIDO', 'CREDORA', 'ANALITICA', false, NULL, 'PATRIMONIO_LIQUIDO', NULL);
INSERT INTO modelo_conta_contabil (id, modelo_versao, conta_pai_id, codigo, nome, grupo, natureza, tipo, conta_redutora, conta_reduzida_id, classificacao_bp, classificacao_dre) VALUES ('41207be1-31f1-46eb-9ff7-c6547a936bfa', 1, 'c0961577-7ab4-434f-8c0c-b68905af18b1', '3.3', 'Resultados Acumulados', 'PATRIMONIO_LIQUIDO', 'CREDORA', 'SINTETICA', false, NULL, 'PATRIMONIO_LIQUIDO', NULL);
INSERT INTO modelo_conta_contabil (id, modelo_versao, conta_pai_id, codigo, nome, grupo, natureza, tipo, conta_redutora, conta_reduzida_id, classificacao_bp, classificacao_dre) VALUES ('37876656-fc0e-45b7-9ab3-3c7d81859797', 1, '41207be1-31f1-46eb-9ff7-c6547a936bfa', '3.3.001', 'Lucros Acumulados', 'PATRIMONIO_LIQUIDO', 'CREDORA', 'ANALITICA', false, NULL, 'PATRIMONIO_LIQUIDO', NULL);
INSERT INTO modelo_conta_contabil (id, modelo_versao, conta_pai_id, codigo, nome, grupo, natureza, tipo, conta_redutora, conta_reduzida_id, classificacao_bp, classificacao_dre) VALUES ('29ac4c17-5259-4594-9a94-2ebe659c74db', 1, '41207be1-31f1-46eb-9ff7-c6547a936bfa', '3.3.002', 'Prejuízos Acumulados', 'PATRIMONIO_LIQUIDO', 'DEVEDORA', 'ANALITICA', false, NULL, 'PATRIMONIO_LIQUIDO', NULL);
INSERT INTO modelo_conta_contabil (id, modelo_versao, conta_pai_id, codigo, nome, grupo, natureza, tipo, conta_redutora, conta_reduzida_id, classificacao_bp, classificacao_dre) VALUES ('e3651cdf-ad42-4dfc-8b49-e09a6a3a4986', 1, 'b30995f5-324e-466c-baea-f0c6b91bd862', '4.1', 'Receita Bruta', 'RECEITA', 'CREDORA', 'SINTETICA', false, NULL, NULL, 'RECEITA_BRUTA');
INSERT INTO modelo_conta_contabil (id, modelo_versao, conta_pai_id, codigo, nome, grupo, natureza, tipo, conta_redutora, conta_reduzida_id, classificacao_bp, classificacao_dre) VALUES ('cdc2035d-4f75-4b6b-aa2a-2dc3500d97af', 1, 'e3651cdf-ad42-4dfc-8b49-e09a6a3a4986', '4.1.001', 'Receita de Venda de Mercadorias', 'RECEITA', 'CREDORA', 'ANALITICA', false, NULL, NULL, 'RECEITA_BRUTA');
INSERT INTO modelo_conta_contabil (id, modelo_versao, conta_pai_id, codigo, nome, grupo, natureza, tipo, conta_redutora, conta_reduzida_id, classificacao_bp, classificacao_dre) VALUES ('d84cf21e-342d-4783-9c53-c2d48eee3933', 1, 'e3651cdf-ad42-4dfc-8b49-e09a6a3a4986', '4.1.002', 'Receita de Venda de Produtos', 'RECEITA', 'CREDORA', 'ANALITICA', false, NULL, NULL, 'RECEITA_BRUTA');
INSERT INTO modelo_conta_contabil (id, modelo_versao, conta_pai_id, codigo, nome, grupo, natureza, tipo, conta_redutora, conta_reduzida_id, classificacao_bp, classificacao_dre) VALUES ('6db8d95e-6861-479a-a4f3-588d066e5573', 1, 'e3651cdf-ad42-4dfc-8b49-e09a6a3a4986', '4.1.003', 'Receita de Prestação de Serviços', 'RECEITA', 'CREDORA', 'ANALITICA', false, NULL, NULL, 'RECEITA_BRUTA');
INSERT INTO modelo_conta_contabil (id, modelo_versao, conta_pai_id, codigo, nome, grupo, natureza, tipo, conta_redutora, conta_reduzida_id, classificacao_bp, classificacao_dre) VALUES ('157326ee-28e2-40a3-bc12-e714bf206934', 1, 'b30995f5-324e-466c-baea-f0c6b91bd862', '4.2', 'Deduções da Receita Bruta', 'RECEITA', 'DEVEDORA', 'SINTETICA', false, NULL, NULL, 'DEDUCOES_RECEITA');
INSERT INTO modelo_conta_contabil (id, modelo_versao, conta_pai_id, codigo, nome, grupo, natureza, tipo, conta_redutora, conta_reduzida_id, classificacao_bp, classificacao_dre) VALUES ('ee7481a0-16f3-40d8-9c8f-e0b9d21ca4a8', 1, '157326ee-28e2-40a3-bc12-e714bf206934', '4.2.001', 'ICMS sobre Vendas', 'RECEITA', 'DEVEDORA', 'ANALITICA', false, NULL, NULL, 'DEDUCOES_RECEITA');
INSERT INTO modelo_conta_contabil (id, modelo_versao, conta_pai_id, codigo, nome, grupo, natureza, tipo, conta_redutora, conta_reduzida_id, classificacao_bp, classificacao_dre) VALUES ('78604233-db9d-40cd-8334-003989bec7e1', 1, '157326ee-28e2-40a3-bc12-e714bf206934', '4.2.002', 'ISS sobre Serviços', 'RECEITA', 'DEVEDORA', 'ANALITICA', false, NULL, NULL, 'DEDUCOES_RECEITA');
INSERT INTO modelo_conta_contabil (id, modelo_versao, conta_pai_id, codigo, nome, grupo, natureza, tipo, conta_redutora, conta_reduzida_id, classificacao_bp, classificacao_dre) VALUES ('fed032d0-45ae-42b4-bd6b-4a267cce3a79', 1, '157326ee-28e2-40a3-bc12-e714bf206934', '4.2.003', 'PIS sobre Receita', 'RECEITA', 'DEVEDORA', 'ANALITICA', false, NULL, NULL, 'DEDUCOES_RECEITA');
INSERT INTO modelo_conta_contabil (id, modelo_versao, conta_pai_id, codigo, nome, grupo, natureza, tipo, conta_redutora, conta_reduzida_id, classificacao_bp, classificacao_dre) VALUES ('d5baab9c-567e-4d73-8351-801c0c391477', 1, '157326ee-28e2-40a3-bc12-e714bf206934', '4.2.004', 'COFINS sobre Receita', 'RECEITA', 'DEVEDORA', 'ANALITICA', false, NULL, NULL, 'DEDUCOES_RECEITA');
INSERT INTO modelo_conta_contabil (id, modelo_versao, conta_pai_id, codigo, nome, grupo, natureza, tipo, conta_redutora, conta_reduzida_id, classificacao_bp, classificacao_dre) VALUES ('96fa278e-d545-4064-b54a-fbf9f2c7cb80', 1, '157326ee-28e2-40a3-bc12-e714bf206934', '4.2.005', 'Devoluções e Cancelamentos de Vendas', 'RECEITA', 'DEVEDORA', 'ANALITICA', false, NULL, NULL, 'DEDUCOES_RECEITA');
INSERT INTO modelo_conta_contabil (id, modelo_versao, conta_pai_id, codigo, nome, grupo, natureza, tipo, conta_redutora, conta_reduzida_id, classificacao_bp, classificacao_dre) VALUES ('e207e791-c02c-4f42-85e3-30ac142bca33', 1, '157326ee-28e2-40a3-bc12-e714bf206934', '4.2.006', 'Descontos Incondicionais Concedidos', 'RECEITA', 'DEVEDORA', 'ANALITICA', false, NULL, NULL, 'DEDUCOES_RECEITA');
INSERT INTO modelo_conta_contabil (id, modelo_versao, conta_pai_id, codigo, nome, grupo, natureza, tipo, conta_redutora, conta_reduzida_id, classificacao_bp, classificacao_dre) VALUES ('b945792c-af42-4302-a275-1d8d9d0e4627', 1, 'b30995f5-324e-466c-baea-f0c6b91bd862', '4.3', 'Receitas Financeiras', 'RECEITA', 'CREDORA', 'SINTETICA', false, NULL, NULL, 'RESULTADO_FINANCEIRO');
INSERT INTO modelo_conta_contabil (id, modelo_versao, conta_pai_id, codigo, nome, grupo, natureza, tipo, conta_redutora, conta_reduzida_id, classificacao_bp, classificacao_dre) VALUES ('c25f4c12-d1da-43c2-8dbc-0ec0e8b6f034', 1, 'b945792c-af42-4302-a275-1d8d9d0e4627', '4.3.001', 'Rendimentos de Aplicações Financeiras', 'RECEITA', 'CREDORA', 'ANALITICA', false, NULL, NULL, 'RESULTADO_FINANCEIRO');
INSERT INTO modelo_conta_contabil (id, modelo_versao, conta_pai_id, codigo, nome, grupo, natureza, tipo, conta_redutora, conta_reduzida_id, classificacao_bp, classificacao_dre) VALUES ('dd320d47-5c74-4aa4-8d39-a37188b14dea', 1, 'b945792c-af42-4302-a275-1d8d9d0e4627', '4.3.002', 'Juros Ativos', 'RECEITA', 'CREDORA', 'ANALITICA', false, NULL, NULL, 'RESULTADO_FINANCEIRO');
INSERT INTO modelo_conta_contabil (id, modelo_versao, conta_pai_id, codigo, nome, grupo, natureza, tipo, conta_redutora, conta_reduzida_id, classificacao_bp, classificacao_dre) VALUES ('c9dc2adc-5382-4791-8690-756e1e8cca85', 1, 'b945792c-af42-4302-a275-1d8d9d0e4627', '4.3.003', 'Descontos Financeiros Obtidos', 'RECEITA', 'CREDORA', 'ANALITICA', false, NULL, NULL, 'RESULTADO_FINANCEIRO');
INSERT INTO modelo_conta_contabil (id, modelo_versao, conta_pai_id, codigo, nome, grupo, natureza, tipo, conta_redutora, conta_reduzida_id, classificacao_bp, classificacao_dre) VALUES ('3ceadf7a-ad80-4808-8c7c-80e99e79b236', 1, 'b30995f5-324e-466c-baea-f0c6b91bd862', '4.4', 'Outras Receitas', 'RECEITA', 'CREDORA', 'SINTETICA', false, NULL, NULL, 'OUTRAS_RECEITAS');
INSERT INTO modelo_conta_contabil (id, modelo_versao, conta_pai_id, codigo, nome, grupo, natureza, tipo, conta_redutora, conta_reduzida_id, classificacao_bp, classificacao_dre) VALUES ('c4d7ff54-0819-4336-89f5-d1ee95b97454', 1, '3ceadf7a-ad80-4808-8c7c-80e99e79b236', '4.4.001', 'Outras Receitas Operacionais', 'RECEITA', 'CREDORA', 'ANALITICA', false, NULL, NULL, 'OUTRAS_RECEITAS');
INSERT INTO modelo_conta_contabil (id, modelo_versao, conta_pai_id, codigo, nome, grupo, natureza, tipo, conta_redutora, conta_reduzida_id, classificacao_bp, classificacao_dre) VALUES ('5ca494b4-f382-472d-8b2b-fc8a6d96afaa', 1, '3ceadf7a-ad80-4808-8c7c-80e99e79b236', '4.4.002', 'Ganhos na Alienação de Ativos', 'RECEITA', 'CREDORA', 'ANALITICA', false, NULL, NULL, 'OUTRAS_RECEITAS');
INSERT INTO modelo_conta_contabil (id, modelo_versao, conta_pai_id, codigo, nome, grupo, natureza, tipo, conta_redutora, conta_reduzida_id, classificacao_bp, classificacao_dre) VALUES ('82a088ab-35b6-4f4e-a01e-f271c824fb7a', 1, 'b48376c1-e6eb-412d-84cc-1bc8ae590cb5', '5.1', 'Custos dos Produtos e Serviços', 'CUSTO', 'DEVEDORA', 'SINTETICA', false, NULL, NULL, 'CUSTOS');
INSERT INTO modelo_conta_contabil (id, modelo_versao, conta_pai_id, codigo, nome, grupo, natureza, tipo, conta_redutora, conta_reduzida_id, classificacao_bp, classificacao_dre) VALUES ('f9bce577-4dfb-4651-9cb8-cddd0600f7c2', 1, '82a088ab-35b6-4f4e-a01e-f271c824fb7a', '5.1.001', 'Custo das Mercadorias Vendidas (CMV)', 'CUSTO', 'DEVEDORA', 'ANALITICA', false, NULL, NULL, 'CUSTOS');
INSERT INTO modelo_conta_contabil (id, modelo_versao, conta_pai_id, codigo, nome, grupo, natureza, tipo, conta_redutora, conta_reduzida_id, classificacao_bp, classificacao_dre) VALUES ('4666d6ba-6ce4-44ae-93b0-3bdb249ff2b3', 1, '82a088ab-35b6-4f4e-a01e-f271c824fb7a', '5.1.002', 'Custo dos Produtos Vendidos (CPV)', 'CUSTO', 'DEVEDORA', 'ANALITICA', false, NULL, NULL, 'CUSTOS');
INSERT INTO modelo_conta_contabil (id, modelo_versao, conta_pai_id, codigo, nome, grupo, natureza, tipo, conta_redutora, conta_reduzida_id, classificacao_bp, classificacao_dre) VALUES ('733a3438-b0e9-41b4-957c-58ce9cd35a06', 1, '82a088ab-35b6-4f4e-a01e-f271c824fb7a', '5.1.003', 'Custo dos Serviços Prestados (CSP)', 'CUSTO', 'DEVEDORA', 'ANALITICA', false, NULL, NULL, 'CUSTOS');
INSERT INTO modelo_conta_contabil (id, modelo_versao, conta_pai_id, codigo, nome, grupo, natureza, tipo, conta_redutora, conta_reduzida_id, classificacao_bp, classificacao_dre) VALUES ('fc3ad96a-a8e4-4567-a125-ecd629c4f4b6', 1, 'b48376c1-e6eb-412d-84cc-1bc8ae590cb5', '5.2', 'Custos de Produção', 'CUSTO', 'DEVEDORA', 'SINTETICA', false, NULL, NULL, 'CUSTOS');
INSERT INTO modelo_conta_contabil (id, modelo_versao, conta_pai_id, codigo, nome, grupo, natureza, tipo, conta_redutora, conta_reduzida_id, classificacao_bp, classificacao_dre) VALUES ('6bcc2b33-09a5-493c-9cc2-134e2581af75', 1, 'fc3ad96a-a8e4-4567-a125-ecd629c4f4b6', '5.2.001', 'Matéria-Prima Consumida', 'CUSTO', 'DEVEDORA', 'ANALITICA', false, NULL, NULL, 'CUSTOS');
INSERT INTO modelo_conta_contabil (id, modelo_versao, conta_pai_id, codigo, nome, grupo, natureza, tipo, conta_redutora, conta_reduzida_id, classificacao_bp, classificacao_dre) VALUES ('1f7986e0-b883-49c5-88b9-341d2e60bbfc', 1, 'fc3ad96a-a8e4-4567-a125-ecd629c4f4b6', '5.2.002', 'Mão de Obra Direta', 'CUSTO', 'DEVEDORA', 'ANALITICA', false, NULL, NULL, 'CUSTOS');
INSERT INTO modelo_conta_contabil (id, modelo_versao, conta_pai_id, codigo, nome, grupo, natureza, tipo, conta_redutora, conta_reduzida_id, classificacao_bp, classificacao_dre) VALUES ('e19b79c4-d545-435f-8c14-7ced31463d00', 1, 'fc3ad96a-a8e4-4567-a125-ecd629c4f4b6', '5.2.003', 'Custos Indiretos de Fabricação', 'CUSTO', 'DEVEDORA', 'ANALITICA', false, NULL, NULL, 'CUSTOS');
INSERT INTO modelo_conta_contabil (id, modelo_versao, conta_pai_id, codigo, nome, grupo, natureza, tipo, conta_redutora, conta_reduzida_id, classificacao_bp, classificacao_dre) VALUES ('5a163350-2429-4e5a-af79-2b2c0c7b9031', 1, 'fc3ad96a-a8e4-4567-a125-ecd629c4f4b6', '5.2.004', 'Depreciação Aplicada à Produção', 'CUSTO', 'DEVEDORA', 'ANALITICA', false, NULL, NULL, 'CUSTOS');
INSERT INTO modelo_conta_contabil (id, modelo_versao, conta_pai_id, codigo, nome, grupo, natureza, tipo, conta_redutora, conta_reduzida_id, classificacao_bp, classificacao_dre) VALUES ('dfc69ba8-85e8-48e5-9a69-8f7207fcc72f', 1, '3c921bec-56f5-4338-9eae-507550c0797a', '6.1', 'Despesas Comerciais', 'DESPESA', 'DEVEDORA', 'SINTETICA', false, NULL, NULL, 'DESPESAS_OPERACIONAIS');
INSERT INTO modelo_conta_contabil (id, modelo_versao, conta_pai_id, codigo, nome, grupo, natureza, tipo, conta_redutora, conta_reduzida_id, classificacao_bp, classificacao_dre) VALUES ('5a1f8315-0c00-4d25-a589-da64c8352b85', 1, 'dfc69ba8-85e8-48e5-9a69-8f7207fcc72f', '6.1.001', 'Salários e Encargos Comerciais', 'DESPESA', 'DEVEDORA', 'ANALITICA', false, NULL, NULL, 'DESPESAS_OPERACIONAIS');
INSERT INTO modelo_conta_contabil (id, modelo_versao, conta_pai_id, codigo, nome, grupo, natureza, tipo, conta_redutora, conta_reduzida_id, classificacao_bp, classificacao_dre) VALUES ('78da979d-fd4f-4e9b-93c7-42eb068efb9c', 1, 'dfc69ba8-85e8-48e5-9a69-8f7207fcc72f', '6.1.002', 'Comissões sobre Vendas', 'DESPESA', 'DEVEDORA', 'ANALITICA', false, NULL, NULL, 'DESPESAS_OPERACIONAIS');
INSERT INTO modelo_conta_contabil (id, modelo_versao, conta_pai_id, codigo, nome, grupo, natureza, tipo, conta_redutora, conta_reduzida_id, classificacao_bp, classificacao_dre) VALUES ('b4438c38-ed44-44e0-85a7-899b159efce2', 1, 'dfc69ba8-85e8-48e5-9a69-8f7207fcc72f', '6.1.003', 'Publicidade e Propaganda', 'DESPESA', 'DEVEDORA', 'ANALITICA', false, NULL, NULL, 'DESPESAS_OPERACIONAIS');
INSERT INTO modelo_conta_contabil (id, modelo_versao, conta_pai_id, codigo, nome, grupo, natureza, tipo, conta_redutora, conta_reduzida_id, classificacao_bp, classificacao_dre) VALUES ('6b710f61-8d86-4d12-820d-d3dc425c8788', 1, 'dfc69ba8-85e8-48e5-9a69-8f7207fcc72f', '6.1.004', 'Fretes sobre Vendas', 'DESPESA', 'DEVEDORA', 'ANALITICA', false, NULL, NULL, 'DESPESAS_OPERACIONAIS');
INSERT INTO modelo_conta_contabil (id, modelo_versao, conta_pai_id, codigo, nome, grupo, natureza, tipo, conta_redutora, conta_reduzida_id, classificacao_bp, classificacao_dre) VALUES ('648a59fb-18e2-4500-92ac-972583dfcc81', 1, 'dfc69ba8-85e8-48e5-9a69-8f7207fcc72f', '6.1.005', 'Depreciação de Ativos Comerciais', 'DESPESA', 'DEVEDORA', 'ANALITICA', false, NULL, NULL, 'DESPESAS_OPERACIONAIS');
INSERT INTO modelo_conta_contabil (id, modelo_versao, conta_pai_id, codigo, nome, grupo, natureza, tipo, conta_redutora, conta_reduzida_id, classificacao_bp, classificacao_dre) VALUES ('2eaa6633-ba55-4bed-ae97-0b60a1f5ab56', 1, '3c921bec-56f5-4338-9eae-507550c0797a', '6.2', 'Despesas Administrativas', 'DESPESA', 'DEVEDORA', 'SINTETICA', false, NULL, NULL, 'DESPESAS_OPERACIONAIS');
INSERT INTO modelo_conta_contabil (id, modelo_versao, conta_pai_id, codigo, nome, grupo, natureza, tipo, conta_redutora, conta_reduzida_id, classificacao_bp, classificacao_dre) VALUES ('52a83fa7-c526-4b03-8e52-b9daa9625969', 1, '2eaa6633-ba55-4bed-ae97-0b60a1f5ab56', '6.2.001', 'Salários e Encargos Administrativos', 'DESPESA', 'DEVEDORA', 'ANALITICA', false, NULL, NULL, 'DESPESAS_OPERACIONAIS');
INSERT INTO modelo_conta_contabil (id, modelo_versao, conta_pai_id, codigo, nome, grupo, natureza, tipo, conta_redutora, conta_reduzida_id, classificacao_bp, classificacao_dre) VALUES ('b8bfad0a-2b84-4b74-91fd-e58ca4453b1b', 1, '2eaa6633-ba55-4bed-ae97-0b60a1f5ab56', '6.2.002', 'Aluguéis', 'DESPESA', 'DEVEDORA', 'ANALITICA', false, NULL, NULL, 'DESPESAS_OPERACIONAIS');
INSERT INTO modelo_conta_contabil (id, modelo_versao, conta_pai_id, codigo, nome, grupo, natureza, tipo, conta_redutora, conta_reduzida_id, classificacao_bp, classificacao_dre) VALUES ('dbecd7a3-f2a0-414a-aca9-c3e618e499ac', 1, '2eaa6633-ba55-4bed-ae97-0b60a1f5ab56', '6.2.003', 'Água, Energia e Telefonia', 'DESPESA', 'DEVEDORA', 'ANALITICA', false, NULL, NULL, 'DESPESAS_OPERACIONAIS');
INSERT INTO modelo_conta_contabil (id, modelo_versao, conta_pai_id, codigo, nome, grupo, natureza, tipo, conta_redutora, conta_reduzida_id, classificacao_bp, classificacao_dre) VALUES ('fdafca02-bf90-48a7-9d75-113277eda5a0', 1, '2eaa6633-ba55-4bed-ae97-0b60a1f5ab56', '6.2.004', 'Serviços de Terceiros', 'DESPESA', 'DEVEDORA', 'ANALITICA', false, NULL, NULL, 'DESPESAS_OPERACIONAIS');
INSERT INTO modelo_conta_contabil (id, modelo_versao, conta_pai_id, codigo, nome, grupo, natureza, tipo, conta_redutora, conta_reduzida_id, classificacao_bp, classificacao_dre) VALUES ('a2dd1b7f-e6d1-4fdb-b8b8-8914b9302753', 1, '2eaa6633-ba55-4bed-ae97-0b60a1f5ab56', '6.2.005', 'Material de Escritório e Consumo', 'DESPESA', 'DEVEDORA', 'ANALITICA', false, NULL, NULL, 'DESPESAS_OPERACIONAIS');
INSERT INTO modelo_conta_contabil (id, modelo_versao, conta_pai_id, codigo, nome, grupo, natureza, tipo, conta_redutora, conta_reduzida_id, classificacao_bp, classificacao_dre) VALUES ('9f13de42-159c-46bb-95b5-1e00e6a371c3', 1, '2eaa6633-ba55-4bed-ae97-0b60a1f5ab56', '6.2.006', 'Depreciação e Amortização Administrativa', 'DESPESA', 'DEVEDORA', 'ANALITICA', false, NULL, NULL, 'DESPESAS_OPERACIONAIS');
INSERT INTO modelo_conta_contabil (id, modelo_versao, conta_pai_id, codigo, nome, grupo, natureza, tipo, conta_redutora, conta_reduzida_id, classificacao_bp, classificacao_dre) VALUES ('4e815ca9-89e4-4545-9674-a04791e9a1ac', 1, '3c921bec-56f5-4338-9eae-507550c0797a', '6.3', 'Despesas Financeiras', 'DESPESA', 'DEVEDORA', 'SINTETICA', false, NULL, NULL, 'RESULTADO_FINANCEIRO');
INSERT INTO modelo_conta_contabil (id, modelo_versao, conta_pai_id, codigo, nome, grupo, natureza, tipo, conta_redutora, conta_reduzida_id, classificacao_bp, classificacao_dre) VALUES ('d6132484-3f11-4cfe-9578-819ab6da7f7b', 1, '4e815ca9-89e4-4545-9674-a04791e9a1ac', '6.3.001', 'Juros Passivos', 'DESPESA', 'DEVEDORA', 'ANALITICA', false, NULL, NULL, 'RESULTADO_FINANCEIRO');
INSERT INTO modelo_conta_contabil (id, modelo_versao, conta_pai_id, codigo, nome, grupo, natureza, tipo, conta_redutora, conta_reduzida_id, classificacao_bp, classificacao_dre) VALUES ('05b07464-b096-409e-a700-81f8ec5a5c00', 1, '4e815ca9-89e4-4545-9674-a04791e9a1ac', '6.3.002', 'Tarifas Bancárias', 'DESPESA', 'DEVEDORA', 'ANALITICA', false, NULL, NULL, 'RESULTADO_FINANCEIRO');
INSERT INTO modelo_conta_contabil (id, modelo_versao, conta_pai_id, codigo, nome, grupo, natureza, tipo, conta_redutora, conta_reduzida_id, classificacao_bp, classificacao_dre) VALUES ('f395d056-9a1b-48b8-93b2-31b6de35febe', 1, '4e815ca9-89e4-4545-9674-a04791e9a1ac', '6.3.003', 'Descontos Financeiros Concedidos', 'DESPESA', 'DEVEDORA', 'ANALITICA', false, NULL, NULL, 'RESULTADO_FINANCEIRO');
INSERT INTO modelo_conta_contabil (id, modelo_versao, conta_pai_id, codigo, nome, grupo, natureza, tipo, conta_redutora, conta_reduzida_id, classificacao_bp, classificacao_dre) VALUES ('dc2362d3-7ccd-4156-9426-1a6ef6972396', 1, '3c921bec-56f5-4338-9eae-507550c0797a', '6.4', 'Tributos sobre o Resultado', 'DESPESA', 'DEVEDORA', 'SINTETICA', false, NULL, NULL, 'TRIBUTOS_SOBRE_RESULTADO');
INSERT INTO modelo_conta_contabil (id, modelo_versao, conta_pai_id, codigo, nome, grupo, natureza, tipo, conta_redutora, conta_reduzida_id, classificacao_bp, classificacao_dre) VALUES ('b4cdc927-afaa-4552-ada6-1a85012d3c50', 1, 'dc2362d3-7ccd-4156-9426-1a6ef6972396', '6.4.001', 'Imposto de Renda da Pessoa Jurídica (IRPJ)', 'DESPESA', 'DEVEDORA', 'ANALITICA', false, NULL, NULL, 'TRIBUTOS_SOBRE_RESULTADO');
INSERT INTO modelo_conta_contabil (id, modelo_versao, conta_pai_id, codigo, nome, grupo, natureza, tipo, conta_redutora, conta_reduzida_id, classificacao_bp, classificacao_dre) VALUES ('3c705fbc-bd4a-495a-b774-4545ed12443b', 1, 'dc2362d3-7ccd-4156-9426-1a6ef6972396', '6.4.002', 'Contribuição Social sobre o Lucro Líquido (CSLL)', 'DESPESA', 'DEVEDORA', 'ANALITICA', false, NULL, NULL, 'TRIBUTOS_SOBRE_RESULTADO');
INSERT INTO modelo_conta_contabil (id, modelo_versao, conta_pai_id, codigo, nome, grupo, natureza, tipo, conta_redutora, conta_reduzida_id, classificacao_bp, classificacao_dre) VALUES ('e928eda2-c0c8-451e-a16f-e0b7d2150f25', 1, '3c921bec-56f5-4338-9eae-507550c0797a', '6.5', 'Outras Despesas', 'DESPESA', 'DEVEDORA', 'SINTETICA', false, NULL, NULL, 'OUTRAS_DESPESAS');
INSERT INTO modelo_conta_contabil (id, modelo_versao, conta_pai_id, codigo, nome, grupo, natureza, tipo, conta_redutora, conta_reduzida_id, classificacao_bp, classificacao_dre) VALUES ('11ee0442-c844-4ed9-a2a1-17858877af60', 1, 'e928eda2-c0c8-451e-a16f-e0b7d2150f25', '6.5.001', 'Outras Despesas Operacionais', 'DESPESA', 'DEVEDORA', 'ANALITICA', false, NULL, NULL, 'OUTRAS_DESPESAS');
INSERT INTO modelo_conta_contabil (id, modelo_versao, conta_pai_id, codigo, nome, grupo, natureza, tipo, conta_redutora, conta_reduzida_id, classificacao_bp, classificacao_dre) VALUES ('9e7b8a47-3ce1-464b-a679-33dbab6f8a99', 1, 'e928eda2-c0c8-451e-a16f-e0b7d2150f25', '6.5.002', 'Perdas na Alienação de Ativos', 'DESPESA', 'DEVEDORA', 'ANALITICA', false, NULL, NULL, 'OUTRAS_DESPESAS');
INSERT INTO modelo_conta_contabil (id, modelo_versao, conta_pai_id, codigo, nome, grupo, natureza, tipo, conta_redutora, conta_reduzida_id, classificacao_bp, classificacao_dre) VALUES ('a66facf3-73d1-4fcd-a55b-3ab6a7714e69', 1, '4614bce9-e286-4ada-93dd-9a8db6313f30', '1.1.02.003', '(-) Perdas Estimadas em Créditos de Liquidação Duvidosa', 'ATIVO', 'CREDORA', 'ANALITICA', true, '27bd7d95-eaac-4dcd-b05c-428d91b70ad5', 'ATIVO_CIRCULANTE', NULL);
INSERT INTO modelo_conta_contabil (id, modelo_versao, conta_pai_id, codigo, nome, grupo, natureza, tipo, conta_redutora, conta_reduzida_id, classificacao_bp, classificacao_dre) VALUES ('deae0b69-5a51-4e8a-90b2-c585153d2b60', 1, '5cbd2acf-0cd4-4679-9089-2e48fa090968', '1.2.03.101', '(-) Depreciação Acumulada de Edificações', 'ATIVO', 'CREDORA', 'ANALITICA', true, '548835ca-2de7-4bad-b5a3-ad190889d95a', 'ATIVO_NAO_CIRCULANTE', NULL);
INSERT INTO modelo_conta_contabil (id, modelo_versao, conta_pai_id, codigo, nome, grupo, natureza, tipo, conta_redutora, conta_reduzida_id, classificacao_bp, classificacao_dre) VALUES ('de582590-657f-4310-a219-3a9c44930d1f', 1, '5cbd2acf-0cd4-4679-9089-2e48fa090968', '1.2.03.102', '(-) Depreciação Acumulada de Máquinas e Equipamentos', 'ATIVO', 'CREDORA', 'ANALITICA', true, '650e451b-1764-47ed-9efc-ac07a4f4b18d', 'ATIVO_NAO_CIRCULANTE', NULL);
INSERT INTO modelo_conta_contabil (id, modelo_versao, conta_pai_id, codigo, nome, grupo, natureza, tipo, conta_redutora, conta_reduzida_id, classificacao_bp, classificacao_dre) VALUES ('faf88871-78b6-473a-b642-b89e21e66dd9', 1, '5cbd2acf-0cd4-4679-9089-2e48fa090968', '1.2.03.103', '(-) Depreciação Acumulada de Móveis e Utensílios', 'ATIVO', 'CREDORA', 'ANALITICA', true, '716d124f-bea1-4d9d-89f0-e76164af9284', 'ATIVO_NAO_CIRCULANTE', NULL);
INSERT INTO modelo_conta_contabil (id, modelo_versao, conta_pai_id, codigo, nome, grupo, natureza, tipo, conta_redutora, conta_reduzida_id, classificacao_bp, classificacao_dre) VALUES ('7527523f-a519-4d14-9c37-01b6d8d05018', 1, '5cbd2acf-0cd4-4679-9089-2e48fa090968', '1.2.03.104', '(-) Depreciação Acumulada de Veículos', 'ATIVO', 'CREDORA', 'ANALITICA', true, '332d9891-2a00-46a8-ac77-4a2b26766064', 'ATIVO_NAO_CIRCULANTE', NULL);
INSERT INTO modelo_conta_contabil (id, modelo_versao, conta_pai_id, codigo, nome, grupo, natureza, tipo, conta_redutora, conta_reduzida_id, classificacao_bp, classificacao_dre) VALUES ('7231e7b4-5744-453f-9e6e-3a5dbfb61da1', 1, '5cbd2acf-0cd4-4679-9089-2e48fa090968', '1.2.03.105', '(-) Depreciação Acumulada de Equipamentos de Informática', 'ATIVO', 'CREDORA', 'ANALITICA', true, '837bd39b-1b3c-49d7-bf15-8acc2fb48a07', 'ATIVO_NAO_CIRCULANTE', NULL);
INSERT INTO modelo_conta_contabil (id, modelo_versao, conta_pai_id, codigo, nome, grupo, natureza, tipo, conta_redutora, conta_reduzida_id, classificacao_bp, classificacao_dre) VALUES ('b6794364-064a-4585-ac3c-a1018ccaa13a', 1, '5cbd2acf-0cd4-4679-9089-2e48fa090968', '1.2.03.106', '(-) Depreciação Acumulada de Instalações', 'ATIVO', 'CREDORA', 'ANALITICA', true, '954d8873-0442-426e-839f-e714ef74f7a8', 'ATIVO_NAO_CIRCULANTE', NULL);
INSERT INTO modelo_conta_contabil (id, modelo_versao, conta_pai_id, codigo, nome, grupo, natureza, tipo, conta_redutora, conta_reduzida_id, classificacao_bp, classificacao_dre) VALUES ('a1572c48-ac4d-49ef-a422-5dbd95792b76', 1, 'd74dd35d-d484-4397-9ed8-38959faf9a96', '1.2.04.101', '(-) Amortização Acumulada', 'ATIVO', 'CREDORA', 'ANALITICA', true, 'fb6d1b00-dbcc-4d65-b08c-19b4aad2131a', 'ATIVO_NAO_CIRCULANTE', NULL);
INSERT INTO modelo_conta_contabil (id, modelo_versao, conta_pai_id, codigo, nome, grupo, natureza, tipo, conta_redutora, conta_reduzida_id, classificacao_bp, classificacao_dre) VALUES ('7b60d927-a485-47cd-b563-dd47d10fb17a', 1, '7cd03eca-0d3c-471f-b1a5-13a5dc085bc0', '3.1.002', '(-) Capital Social a Integralizar', 'PATRIMONIO_LIQUIDO', 'DEVEDORA', 'ANALITICA', true, '103b80fe-0575-4dac-b6f1-b5df7c2822a7', 'PATRIMONIO_LIQUIDO', NULL);

--
--

-- ===== Chaves, índices, constraints e triggers =====
--
--

--
-- Name: alocacao_estoque alocacao_estoque_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY alocacao_estoque
    ADD CONSTRAINT alocacao_estoque_pkey PRIMARY KEY (saida_id, entrada_id);

--
-- Name: auditoria_evento auditoria_evento_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY auditoria_evento
    ADD CONSTRAINT auditoria_evento_pkey PRIMARY KEY (id);

--
-- Name: classificacao_fluxo_caixa classificacao_fluxo_caixa_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY classificacao_fluxo_caixa
    ADD CONSTRAINT classificacao_fluxo_caixa_pkey PRIMARY KEY (lancamento_id);

--
-- Name: conta_contabil conta_contabil_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY conta_contabil
    ADD CONSTRAINT conta_contabil_pkey PRIMARY KEY (id);

--
-- Name: empresa empresa_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY empresa
    ADD CONSTRAINT empresa_pkey PRIMARY KEY (id);

--
-- Name: exercicio_contabil exercicio_contabil_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY exercicio_contabil
    ADD CONSTRAINT exercicio_contabil_pkey PRIMARY KEY (id);

--
-- Name: lancamento_contabil lancamento_contabil_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY lancamento_contabil
    ADD CONSTRAINT lancamento_contabil_pkey PRIMARY KEY (id);

--
-- Name: lote_estoque lote_estoque_empresa_id_produto_id_entrada_id_key; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY lote_estoque
    ADD CONSTRAINT lote_estoque_empresa_id_produto_id_entrada_id_key UNIQUE (empresa_id, produto_id, entrada_id);

--
-- Name: lote_estoque lote_estoque_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY lote_estoque
    ADD CONSTRAINT lote_estoque_pkey PRIMARY KEY (entrada_id);

--
-- Name: modelo_conta_contabil modelo_conta_contabil_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY modelo_conta_contabil
    ADD CONSTRAINT modelo_conta_contabil_pkey PRIMARY KEY (id);

--
-- Name: modelo_plano_contas modelo_plano_contas_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY modelo_plano_contas
    ADD CONSTRAINT modelo_plano_contas_pkey PRIMARY KEY (versao);

--
-- Name: movimento_estoque movimento_estoque_empresa_id_produto_id_id_tipo_key; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY movimento_estoque
    ADD CONSTRAINT movimento_estoque_empresa_id_produto_id_id_tipo_key UNIQUE (empresa_id, produto_id, id, tipo);

--
-- Name: movimento_estoque movimento_estoque_ordem_key; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY movimento_estoque
    ADD CONSTRAINT movimento_estoque_ordem_key UNIQUE (ordem);

--
-- Name: movimento_estoque movimento_estoque_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY movimento_estoque
    ADD CONSTRAINT movimento_estoque_pkey PRIMARY KEY (id);

--
-- Name: operacao_lancamento operacao_lancamento_lancamento_id_key; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY operacao_lancamento
    ADD CONSTRAINT operacao_lancamento_lancamento_id_key UNIQUE (lancamento_id);

--
-- Name: operacao_lancamento operacao_lancamento_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY operacao_lancamento
    ADD CONSTRAINT operacao_lancamento_pkey PRIMARY KEY (empresa_id, operacao_id);

--
-- Name: partida_contabil partida_contabil_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY partida_contabil
    ADD CONSTRAINT partida_contabil_pkey PRIMARY KEY (id);

--
-- Name: periodo_contabil periodo_contabil_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY periodo_contabil
    ADD CONSTRAINT periodo_contabil_pkey PRIMARY KEY (id);

--
-- Name: sequencia_lancamento pk_sequencia_lancamento; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY sequencia_lancamento
    ADD CONSTRAINT pk_sequencia_lancamento PRIMARY KEY (empresa_id, exercicio_id);

--
-- Name: plano_contas plano_contas_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY plano_contas
    ADD CONSTRAINT plano_contas_pkey PRIMARY KEY (id);

--
-- Name: produto_estoque produto_estoque_empresa_id_codigo_key; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY produto_estoque
    ADD CONSTRAINT produto_estoque_empresa_id_codigo_key UNIQUE (empresa_id, codigo);

--
-- Name: produto_estoque produto_estoque_empresa_id_id_key; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY produto_estoque
    ADD CONSTRAINT produto_estoque_empresa_id_id_key UNIQUE (empresa_id, id);

--
-- Name: produto_estoque produto_estoque_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY produto_estoque
    ADD CONSTRAINT produto_estoque_pkey PRIMARY KEY (id);

--
-- Name: conta_contabil uq_conta_codigo; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY conta_contabil
    ADD CONSTRAINT uq_conta_codigo UNIQUE (plano_contas_id, codigo);

--
-- Name: conta_contabil uq_conta_modelo; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY conta_contabil
    ADD CONSTRAINT uq_conta_modelo UNIQUE (plano_contas_id, modelo_conta_id);

--
-- Name: conta_contabil uq_conta_plano_id; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY conta_contabil
    ADD CONSTRAINT uq_conta_plano_id UNIQUE (plano_contas_id, id);

--
-- Name: exercicio_contabil uq_exercicio_continuidade_origem; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY exercicio_contabil
    ADD CONSTRAINT uq_exercicio_continuidade_origem UNIQUE (exercicio_origem_id);

--
-- Name: exercicio_contabil uq_exercicio_empresa_ano; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY exercicio_contabil
    ADD CONSTRAINT uq_exercicio_empresa_ano UNIQUE (empresa_id, ano);

--
-- Name: exercicio_contabil uq_exercicio_id_empresa; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY exercicio_contabil
    ADD CONSTRAINT uq_exercicio_id_empresa UNIQUE (id, empresa_id);

--
-- Name: exercicio_contabil uq_exercicio_id_empresa_ano; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY exercicio_contabil
    ADD CONSTRAINT uq_exercicio_id_empresa_ano UNIQUE (id, empresa_id, ano);

--
-- Name: lancamento_contabil uq_lancamento_id_empresa; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY lancamento_contabil
    ADD CONSTRAINT uq_lancamento_id_empresa UNIQUE (id, empresa_id);

--
-- Name: lancamento_contabil uq_lancamento_id_plano; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY lancamento_contabil
    ADD CONSTRAINT uq_lancamento_id_plano UNIQUE (id, plano_contas_id);

--
-- Name: lancamento_contabil uq_lancamento_numero_empresa_exercicio; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY lancamento_contabil
    ADD CONSTRAINT uq_lancamento_numero_empresa_exercicio UNIQUE (empresa_id, exercicio_id, numero);

--
-- Name: modelo_conta_contabil uq_modelo_conta_codigo; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY modelo_conta_contabil
    ADD CONSTRAINT uq_modelo_conta_codigo UNIQUE (modelo_versao, codigo);

--
-- Name: modelo_conta_contabil uq_modelo_conta_versao_id; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY modelo_conta_contabil
    ADD CONSTRAINT uq_modelo_conta_versao_id UNIQUE (modelo_versao, id);

--
-- Name: periodo_contabil uq_periodo_exercicio_mes; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY periodo_contabil
    ADD CONSTRAINT uq_periodo_exercicio_mes UNIQUE (exercicio_id, mes);

--
-- Name: periodo_contabil uq_periodo_id_empresa; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY periodo_contabil
    ADD CONSTRAINT uq_periodo_id_empresa UNIQUE (id, empresa_id);

--
-- Name: periodo_contabil uq_periodo_id_empresa_exercicio; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY periodo_contabil
    ADD CONSTRAINT uq_periodo_id_empresa_exercicio UNIQUE (id, empresa_id, exercicio_id);

--
-- Name: plano_contas uq_plano_contas_empresa; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY plano_contas
    ADD CONSTRAINT uq_plano_contas_empresa UNIQUE (empresa_id);

--
-- Name: plano_contas uq_plano_contas_id_empresa; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY plano_contas
    ADD CONSTRAINT uq_plano_contas_id_empresa UNIQUE (id, empresa_id);

--
-- Name: plano_contas uq_plano_contas_id_versao; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY plano_contas
    ADD CONSTRAINT uq_plano_contas_id_versao UNIQUE (id, modelo_versao);

--
-- Name: usuario usuario_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY usuario
    ADD CONSTRAINT usuario_pkey PRIMARY KEY (id);

--
-- Name: idx_auditoria_empresa_data; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_auditoria_empresa_data ON auditoria_evento USING btree (empresa_id, ocorrido_em DESC);

--
-- Name: idx_auditoria_entidade; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_auditoria_entidade ON auditoria_evento USING btree (entidade, entidade_id);

--
-- Name: idx_auditoria_usuario_data; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_auditoria_usuario_data ON auditoria_evento USING btree (usuario_id, ocorrido_em DESC);

--
-- Name: idx_conta_contabil_ativa; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_conta_contabil_ativa ON conta_contabil USING btree (plano_contas_id, ativa);

--
-- Name: idx_conta_contabil_pai; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_conta_contabil_pai ON conta_contabil USING btree (plano_contas_id, conta_pai_id);

--
-- Name: idx_empresa_usuario; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_empresa_usuario ON empresa USING btree (usuario_id);

--
-- Name: idx_exercicio_empresa_status; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_exercicio_empresa_status ON exercicio_contabil USING btree (empresa_id, status);

--
-- Name: idx_modelo_conta_pai; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_modelo_conta_pai ON modelo_conta_contabil USING btree (modelo_versao, conta_pai_id);

--
-- Name: idx_periodo_empresa_data; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_periodo_empresa_data ON periodo_contabil USING btree (empresa_id, data_inicio, data_fim);

--
-- Name: idx_periodo_exercicio_status; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX idx_periodo_exercicio_status ON periodo_contabil USING btree (exercicio_id, status);

--
-- Name: ix_alocacao_estoque_entrada; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_alocacao_estoque_entrada ON alocacao_estoque USING btree (entrada_id);

--
-- Name: ix_lancamento_empresa_data; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_lancamento_empresa_data ON lancamento_contabil USING btree (empresa_id, data);

--
-- Name: ix_lancamento_periodo_status; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_lancamento_periodo_status ON lancamento_contabil USING btree (periodo_id, status);

--
-- Name: ix_lancamento_plano; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_lancamento_plano ON lancamento_contabil USING btree (plano_contas_id);

--
-- Name: ix_movimento_estoque_lancamento; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_movimento_estoque_lancamento ON movimento_estoque USING btree (empresa_id, lancamento_id);

--
-- Name: ix_movimento_estoque_produto_ordem; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_movimento_estoque_produto_ordem ON movimento_estoque USING btree (empresa_id, produto_id, data, ordem);

--
-- Name: ix_partida_conta; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_partida_conta ON partida_contabil USING btree (conta_contabil_id);

--
-- Name: ix_partida_lancamento; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX ix_partida_lancamento ON partida_contabil USING btree (lancamento_id);

--
-- Name: uk_empresa_cnpj; Type: INDEX; Schema: public; Owner: -
--

CREATE UNIQUE INDEX uk_empresa_cnpj ON empresa USING btree (cnpj) WHERE (cnpj IS NOT NULL);

--
-- Name: uk_usuario_email; Type: INDEX; Schema: public; Owner: -
--

CREATE UNIQUE INDEX uk_usuario_email ON usuario USING btree (lower((email)::text));

--
-- Name: uq_lancamento_encerramento_exercicio; Type: INDEX; Schema: public; Owner: -
--

CREATE UNIQUE INDEX uq_lancamento_encerramento_exercicio ON lancamento_contabil USING btree (empresa_id, exercicio_id) WHERE ((origem)::text = 'ENCERRAMENTO'::text);

--
-- Name: uq_lancamento_estorno_unico; Type: INDEX; Schema: public; Owner: -
--

CREATE UNIQUE INDEX uq_lancamento_estorno_unico ON lancamento_contabil USING btree (estorno_de_id) WHERE (estorno_de_id IS NOT NULL);

--
-- Name: auditoria_evento trg_auditoria_imutavel; Type: TRIGGER; Schema: public; Owner: -
--

CREATE TRIGGER trg_auditoria_imutavel BEFORE DELETE OR UPDATE ON auditoria_evento FOR EACH ROW EXECUTE FUNCTION impedir_alteracao_auditoria();

--
-- Name: movimento_estoque trg_exigir_contabilizacao_estoque; Type: TRIGGER; Schema: public; Owner: -
--

CREATE CONSTRAINT TRIGGER trg_exigir_contabilizacao_estoque AFTER INSERT OR UPDATE ON movimento_estoque DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION exigir_contabilizacao_estoque();

--
-- Name: partida_contabil trg_partida_somente_em_rascunho; Type: TRIGGER; Schema: public; Owner: -
--

CREATE TRIGGER trg_partida_somente_em_rascunho BEFORE INSERT OR DELETE OR UPDATE ON partida_contabil FOR EACH ROW EXECUTE FUNCTION proteger_partida_lancamento_rascunho();

--
-- Name: lancamento_contabil trg_proteger_abertura_com_lotes_iniciais; Type: TRIGGER; Schema: public; Owner: -
--

CREATE TRIGGER trg_proteger_abertura_com_lotes_iniciais BEFORE UPDATE OF status ON lancamento_contabil FOR EACH ROW EXECUTE FUNCTION proteger_abertura_com_lotes_iniciais();

--
-- Name: periodo_contabil trg_proteger_calendario_periodos; Type: TRIGGER; Schema: public; Owner: -
--

CREATE TRIGGER trg_proteger_calendario_periodos BEFORE INSERT OR DELETE OR UPDATE ON periodo_contabil FOR EACH ROW EXECUTE FUNCTION proteger_calendario_periodos();

--
-- Name: exercicio_contabil trg_proteger_ordem_exercicios; Type: TRIGGER; Schema: public; Owner: -
--

CREATE TRIGGER trg_proteger_ordem_exercicios BEFORE INSERT OR DELETE OR UPDATE ON exercicio_contabil FOR EACH ROW EXECUTE FUNCTION proteger_ordem_exercicios();

--
-- Name: lancamento_contabil trg_validar_transicao_lancamento; Type: TRIGGER; Schema: public; Owner: -
--

CREATE TRIGGER trg_validar_transicao_lancamento BEFORE DELETE OR UPDATE ON lancamento_contabil FOR EACH ROW EXECUTE FUNCTION validar_transicao_lancamento();

--
-- Name: alocacao_estoque alocacao_estoque_empresa_id_produto_id_entrada_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY alocacao_estoque
    ADD CONSTRAINT alocacao_estoque_empresa_id_produto_id_entrada_id_fkey FOREIGN KEY (empresa_id, produto_id, entrada_id) REFERENCES lote_estoque(empresa_id, produto_id, entrada_id);

--
-- Name: alocacao_estoque alocacao_estoque_empresa_id_produto_id_saida_id_tipo_saida_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY alocacao_estoque
    ADD CONSTRAINT alocacao_estoque_empresa_id_produto_id_saida_id_tipo_saida_fkey FOREIGN KEY (empresa_id, produto_id, saida_id, tipo_saida) REFERENCES movimento_estoque(empresa_id, produto_id, id, tipo);

--
-- Name: classificacao_fluxo_caixa classificacao_fluxo_caixa_lancamento_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY classificacao_fluxo_caixa
    ADD CONSTRAINT classificacao_fluxo_caixa_lancamento_id_fkey FOREIGN KEY (lancamento_id) REFERENCES lancamento_contabil(id);

--
-- Name: auditoria_evento fk_auditoria_empresa; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY auditoria_evento
    ADD CONSTRAINT fk_auditoria_empresa FOREIGN KEY (empresa_id) REFERENCES empresa(id) ON DELETE RESTRICT;

--
-- Name: auditoria_evento fk_auditoria_usuario; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY auditoria_evento
    ADD CONSTRAINT fk_auditoria_usuario FOREIGN KEY (usuario_id) REFERENCES usuario(id) ON DELETE SET NULL;

--
-- Name: conta_contabil fk_conta_modelo; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY conta_contabil
    ADD CONSTRAINT fk_conta_modelo FOREIGN KEY (modelo_versao, modelo_conta_id) REFERENCES modelo_conta_contabil(modelo_versao, id) ON DELETE RESTRICT;

--
-- Name: conta_contabil fk_conta_pai; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY conta_contabil
    ADD CONSTRAINT fk_conta_pai FOREIGN KEY (plano_contas_id, conta_pai_id) REFERENCES conta_contabil(plano_contas_id, id) ON DELETE RESTRICT;

--
-- Name: conta_contabil fk_conta_plano_versao; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY conta_contabil
    ADD CONSTRAINT fk_conta_plano_versao FOREIGN KEY (plano_contas_id, modelo_versao) REFERENCES plano_contas(id, modelo_versao) ON DELETE RESTRICT;

--
-- Name: conta_contabil fk_conta_reduzida; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY conta_contabil
    ADD CONSTRAINT fk_conta_reduzida FOREIGN KEY (plano_contas_id, conta_reduzida_id) REFERENCES conta_contabil(plano_contas_id, id) ON DELETE RESTRICT;

--
-- Name: empresa fk_empresa_arquivada_por; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY empresa
    ADD CONSTRAINT fk_empresa_arquivada_por FOREIGN KEY (arquivada_por) REFERENCES usuario(id) ON DELETE RESTRICT;

--
-- Name: empresa fk_empresa_usuario; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY empresa
    ADD CONSTRAINT fk_empresa_usuario FOREIGN KEY (usuario_id) REFERENCES usuario(id) ON DELETE RESTRICT;

--
-- Name: exercicio_contabil fk_exercicio_continuidade_empresa; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY exercicio_contabil
    ADD CONSTRAINT fk_exercicio_continuidade_empresa FOREIGN KEY (exercicio_origem_id, empresa_id) REFERENCES exercicio_contabil(id, empresa_id) ON DELETE RESTRICT;

--
-- Name: exercicio_contabil fk_exercicio_empresa; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY exercicio_contabil
    ADD CONSTRAINT fk_exercicio_empresa FOREIGN KEY (empresa_id) REFERENCES empresa(id) ON DELETE RESTRICT;

--
-- Name: lancamento_contabil fk_lancamento_confirmado_por; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY lancamento_contabil
    ADD CONSTRAINT fk_lancamento_confirmado_por FOREIGN KEY (confirmado_por) REFERENCES usuario(id) ON DELETE RESTRICT;

--
-- Name: lancamento_contabil fk_lancamento_criado_por; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY lancamento_contabil
    ADD CONSTRAINT fk_lancamento_criado_por FOREIGN KEY (criado_por) REFERENCES usuario(id) ON DELETE SET NULL;

--
-- Name: lancamento_contabil fk_lancamento_empresa; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY lancamento_contabil
    ADD CONSTRAINT fk_lancamento_empresa FOREIGN KEY (empresa_id) REFERENCES empresa(id) ON DELETE RESTRICT;

--
-- Name: lancamento_contabil fk_lancamento_estorno_original_empresa; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY lancamento_contabil
    ADD CONSTRAINT fk_lancamento_estorno_original_empresa FOREIGN KEY (estorno_de_id, empresa_id) REFERENCES lancamento_contabil(id, empresa_id) ON DELETE RESTRICT;

--
-- Name: lancamento_contabil fk_lancamento_exercicio_empresa; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY lancamento_contabil
    ADD CONSTRAINT fk_lancamento_exercicio_empresa FOREIGN KEY (exercicio_id, empresa_id) REFERENCES exercicio_contabil(id, empresa_id) ON DELETE RESTRICT;

--
-- Name: lancamento_contabil fk_lancamento_periodo_empresa_exercicio; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY lancamento_contabil
    ADD CONSTRAINT fk_lancamento_periodo_empresa_exercicio FOREIGN KEY (periodo_id, empresa_id, exercicio_id) REFERENCES periodo_contabil(id, empresa_id, exercicio_id) ON DELETE RESTRICT;

--
-- Name: lancamento_contabil fk_lancamento_plano_empresa; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY lancamento_contabil
    ADD CONSTRAINT fk_lancamento_plano_empresa FOREIGN KEY (plano_contas_id, empresa_id) REFERENCES plano_contas(id, empresa_id) ON DELETE RESTRICT;

--
-- Name: modelo_conta_contabil fk_modelo_conta_pai; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY modelo_conta_contabil
    ADD CONSTRAINT fk_modelo_conta_pai FOREIGN KEY (modelo_versao, conta_pai_id) REFERENCES modelo_conta_contabil(modelo_versao, id) ON DELETE RESTRICT;

--
-- Name: modelo_conta_contabil fk_modelo_conta_reduzida; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY modelo_conta_contabil
    ADD CONSTRAINT fk_modelo_conta_reduzida FOREIGN KEY (modelo_versao, conta_reduzida_id) REFERENCES modelo_conta_contabil(modelo_versao, id) ON DELETE RESTRICT;

--
-- Name: modelo_conta_contabil fk_modelo_conta_versao; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY modelo_conta_contabil
    ADD CONSTRAINT fk_modelo_conta_versao FOREIGN KEY (modelo_versao) REFERENCES modelo_plano_contas(versao) ON DELETE RESTRICT;

--
-- Name: partida_contabil fk_partida_conta_mesmo_plano; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY partida_contabil
    ADD CONSTRAINT fk_partida_conta_mesmo_plano FOREIGN KEY (plano_contas_id, conta_contabil_id) REFERENCES conta_contabil(plano_contas_id, id) ON DELETE RESTRICT;

--
-- Name: partida_contabil fk_partida_lancamento_plano; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY partida_contabil
    ADD CONSTRAINT fk_partida_lancamento_plano FOREIGN KEY (lancamento_id, plano_contas_id) REFERENCES lancamento_contabil(id, plano_contas_id) ON DELETE RESTRICT;

--
-- Name: periodo_contabil fk_periodo_exercicio; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY periodo_contabil
    ADD CONSTRAINT fk_periodo_exercicio FOREIGN KEY (exercicio_id, empresa_id, ano) REFERENCES exercicio_contabil(id, empresa_id, ano) ON DELETE RESTRICT;

--
-- Name: plano_contas fk_plano_contas_empresa; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY plano_contas
    ADD CONSTRAINT fk_plano_contas_empresa FOREIGN KEY (empresa_id) REFERENCES empresa(id) ON DELETE RESTRICT;

--
-- Name: plano_contas fk_plano_contas_modelo; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY plano_contas
    ADD CONSTRAINT fk_plano_contas_modelo FOREIGN KEY (modelo_versao) REFERENCES modelo_plano_contas(versao) ON DELETE RESTRICT;

--
-- Name: sequencia_lancamento fk_sequencia_lancamento_exercicio; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY sequencia_lancamento
    ADD CONSTRAINT fk_sequencia_lancamento_exercicio FOREIGN KEY (exercicio_id, empresa_id) REFERENCES exercicio_contabil(id, empresa_id) ON DELETE RESTRICT;

--
-- Name: lote_estoque lote_estoque_empresa_id_produto_id_entrada_id_tipo_entrada_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY lote_estoque
    ADD CONSTRAINT lote_estoque_empresa_id_produto_id_entrada_id_tipo_entrada_fkey FOREIGN KEY (empresa_id, produto_id, entrada_id, tipo_entrada) REFERENCES movimento_estoque(empresa_id, produto_id, id, tipo);

--
-- Name: movimento_estoque movimento_estoque_empresa_id_produto_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY movimento_estoque
    ADD CONSTRAINT movimento_estoque_empresa_id_produto_id_fkey FOREIGN KEY (empresa_id, produto_id) REFERENCES produto_estoque(empresa_id, id);

--
-- Name: movimento_estoque movimento_estoque_lancamento_id_empresa_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY movimento_estoque
    ADD CONSTRAINT movimento_estoque_lancamento_id_empresa_id_fkey FOREIGN KEY (lancamento_id, empresa_id) REFERENCES lancamento_contabil(id, empresa_id);

--
-- Name: movimento_estoque movimento_estoque_periodo_id_empresa_id_exercicio_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY movimento_estoque
    ADD CONSTRAINT movimento_estoque_periodo_id_empresa_id_exercicio_id_fkey FOREIGN KEY (periodo_id, empresa_id, exercicio_id) REFERENCES periodo_contabil(id, empresa_id, exercicio_id);

--
-- Name: movimento_estoque movimento_estoque_usuario_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY movimento_estoque
    ADD CONSTRAINT movimento_estoque_usuario_id_fkey FOREIGN KEY (usuario_id) REFERENCES usuario(id);

--
-- Name: operacao_lancamento operacao_lancamento_empresa_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY operacao_lancamento
    ADD CONSTRAINT operacao_lancamento_empresa_id_fkey FOREIGN KEY (empresa_id) REFERENCES empresa(id);

--
-- Name: operacao_lancamento operacao_lancamento_lancamento_id_empresa_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY operacao_lancamento
    ADD CONSTRAINT operacao_lancamento_lancamento_id_empresa_id_fkey FOREIGN KEY (lancamento_id, empresa_id) REFERENCES lancamento_contabil(id, empresa_id);

--
-- Name: produto_estoque produto_estoque_empresa_id_fkey; Type: FK CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY produto_estoque
    ADD CONSTRAINT produto_estoque_empresa_id_fkey FOREIGN KEY (empresa_id) REFERENCES empresa(id);

--
--

RESET check_function_bodies;
