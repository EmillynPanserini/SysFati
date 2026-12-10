# SysFati

Sistema contábil educacional com escrituração única, livros, demonstrações e estoque PEPS. Interface clara com cabeçalho horizontal, empresa ativa e modal global de lançamento.

Créditos ao LEX por ajudar na resolução do sistema, Pedro Vitor Ferreira Martins.

## Versão online

Versão completa de portfólio: [https://sysfati-demo.onrender.com](https://sysfati-demo.onrender.com). Crie sua conta para usar; não utilize dados contábeis reais e guarde sua senha (não há recuperação). O serviço gratuito pode levar cerca de um minuto para acordar. Hospedagem e limitações em `DEPLOY-CLOUD.txt`.

## Licença

Software proprietário: todos os direitos reservados ([LICENSE](LICENSE)). O código está publicado para consulta e não é de código aberto. A autorização do titular do LEX para o uso de elementos originados desse projeto foi confirmada pela responsável pelo SysFati. Componentes de terceiros seguem as próprias licenças, descritas em [AVISOS-LEGAIS.txt](AVISOS-LEGAIS.txt), inclusive a referência ao código-fonte do OpenPDF (MPL 2.0).

*Proprietary software, all rights reserved. See [LICENSE](LICENSE) and [AVISOS-LEGAIS.txt](AVISOS-LEGAIS.txt).*

## Executar localmente

Requisitos: Java 21, PostgreSQL e Node 24 (>=24.11.0 e <25). As versões exatas de bibliotecas estão em `pom.xml` e `frontend/package-lock.json`.

O ambiente definitivo usa `sysfati_local` e o papel dedicado `sysfati_app`; o banco anterior `sysfati` é preservado. O pacote SysFati 1.0.0 é operado pelos scripts abaixo, que leem a credencial DPAPI local do usuário Windows (`%LOCALAPPDATA%\SysFati\local-app.credential.xml`, papel `sysfati_app`) sem alterar variáveis globais. Em outro computador, configure um banco exclusivo e um usuário com acesso a ele. Informe as credenciais no ambiente; não as salve no repositório. Flyway aplica as migrations na inicialização. Não aponte testes ao banco utilizado no dia a dia.

| Ação | Comando |
|---|---|
| Iniciar (segundo plano, porta 8081) | `powershell -ExecutionPolicy Bypass -File scripts\iniciar.ps1` |
| Encerrar | `powershell -ExecutionPolicy Bypass -File scripts\parar.ps1` |
| Backup de `sysfati_local` | `powershell -ExecutionPolicy Bypass -File scripts\backup.ps1` (destino `%USERPROFILE%\Backups\SysFati`) |
| Restaurar em banco novo | `$env:PGPASSWORD=...; powershell -ExecutionPolicy Bypass -File scripts\restaurar.ps1 -Arquivo <dump> -Banco <novo> -Usuario <papel>` |

Para desenvolvimento com recarga:

```powershell
$env:DB_URL = 'jdbc:postgresql://127.0.0.1:5432/sysfati_local'
$env:DB_USERNAME = 'sysfati_app'
# Defina DB_PASSWORD pelo seu mecanismo local de segredos.
if (-not $env:DB_PASSWORD) { throw 'Configure DB_PASSWORD.' }
.\mvnw.cmd spring-boot:run '-Dspring-boot.run.profiles=local' '-Dspring-boot.run.arguments=--server.address=127.0.0.1 --server.port=8081'
```

Em outro terminal:

```powershell
Set-Location frontend
npm.cmd ci
$env:SYSFATI_API_TARGET = 'http://127.0.0.1:8081'
npm.cmd run dev
```

Abra a URL exibida pelo Vite. Cadastre seu usuário e sua primeira empresa, informando o mês inicial de escrituração. O plano padrão e o calendário são preparados automaticamente. O perfil `local` utiliza HTTP em loopback; o perfil `prod` exige a configuração segura já existente e não deve ser usado como atalho para testes.

## Fluxos de uso

- **Novo Lançamento:** data, histórico, débito, crédito e valor. Confirmar grava a operação nos livros. A opção Lançamento composto fica no mesmo modal. A confirmação é transacional e idempotente; em resposta incerta, consulte o identificador ou reenvie a mesma operação pelo modal. Rascunhos legítimos continuam recuperáveis em Consultar lançamentos. A data identifica exercício e competência.
- **Cadastros:** o plano é provisionado com a empresa. Novas contas herdam grupo, natureza e hierarquia da conta de referência; descrição e situação podem ser editadas. A classificação da DFC é configurável. A importação XLSX usa as colunas `codigo`, `descricao`, `referencia`, `ativa`, todas como texto; códigos existentes são atualizados, novos códigos usam uma referência já presente no plano. O lote inteiro é rejeitado se houver linha inválida. Exporte o plano como modelo.
- **Balancete Inicial:** preencha saldos devedores e credores diretamente na tabela de contas elegíveis. Aberturas podem ser corrigidas por estorno e nova abertura controlada quando não houver dependências impeditivas. Débitos devem igualar créditos; não há contrapartida artificial. Estoque inicial importa os lotes associados à abertura já registrada, sem nova contabilização.
- **Livros e relatórios:** escolha empresa, exercício e período; o resultado carrega automaticamente e pode ser exportado em PDF ou Excel. Os arquivos respeitam o recorte efetivamente consultado. Valores monetários são numéricos quando representáveis com segurança no Excel; extremos são texto decimal exato com comentário identificador. Códigos e descrições permanecem texto, datas são tipadas.
- **DFC direta:** usa caixa/equivalentes configurados no plano, exclui transferências internas e fatos sem caixa e separa a abertura. Fluxos compostos ambíguos pedem classificação explícita, auditada e reconciliada antes da exportação; estornos reutilizam a classificação invertida do original.
- **Estoque:** acesse Produtos, Entradas e Saídas, Ficha PEPS ou Posição de Estoque. A posição é atual; não representa saldo histórico. A ficha identifica os lotes consumidos em cada saída. Compras/vendas geram a escrituração e o CMV aplicável. Corrija operações efetivadas por estorno, nunca por edição dos lançamentos.
- **Fechamento e continuidade:** acesso pelo Contexto contábil; confira pendências, saldos e resultado antes de confirmar o encerramento e a transferência. Exercícios realmente vazios têm continuidade automática auditável.
- **Trocar Empresa:** seleciona e gerencia empresas mantendo a sessão e o isolamento dos dados.

## Verificar e empacotar

Configure `TEST_DB_URL`, `TEST_DB_USERNAME` e `TEST_DB_PASSWORD` para uma instância de teste isolada. Os testes exigem o banco `sysfati_test` e o papel restrito `sysfati_teste` (sem SUPERUSER, CREATEDB, CREATEROLE, REPLICATION ou BYPASSRLS); o superusuário da instância isolada só prepara o ambiente com `scripts/preparar-banco-teste.ps1`. A instância não deve conter bancos de desenvolvimento/produção acessíveis ao papel de teste.

```powershell
.\mvnw.cmd clean test
Set-Location frontend
npm.cmd run typecheck
npm.cmd run lint
npm.cmd test
npm.cmd run build
$env:SYSFATI_BROWSER_CHANNEL = 'chrome' # ou Chromium instalado pelo Playwright
npm.cmd run test:browser
Set-Location ..
.\mvnw.cmd -Pdistribuicao package
```

O pacote `target/sysfati-1.0.0.jar` inclui o frontend de `frontend/dist`. Com as variáveis de banco configuradas, execute:

```powershell
java -jar target/sysfati-1.0.0.jar --spring.profiles.active=local --server.address=127.0.0.1 --server.port=8081
```

Abra http://127.0.0.1:8081; esse modo dispensa o Vite. `scripts\package-prod.ps1 -Offline` gera o pacote e confere seu conteúdo.
