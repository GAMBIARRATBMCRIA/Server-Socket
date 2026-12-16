# Documentação Técnica — Sincronizador Remoto (`cliente_assis_prova` & `server_assis_prova`)

> **Propósito deste documento:** Referência técnica completa para desenvolvedores e IAs sobre o funcionamento, arquitetura, protocolo de rede, formatos de persistência, fluxo de concorrência e peculiaridades de implementação dos módulos `cliente_assis_prova` e `server_assis_prova`, dispensando a leitura integral do código-fonte.

---

## 1. Visão Geral

O par **`cliente_assis_prova`** e **`server_assis_prova`** implementa um sistema de **sincronização contínua unidirecional (Cliente $\rightarrow$ Servidor)** em Java 8 puro (sem dependências externas), projetado para coletar e manter espelhada no servidor a pasta `Documents` (ou uma subpasta específica) das estações de trabalho de um laboratório.

### Características Principais
* **Descoberta automática na rede (Zero-Config):** O cliente encontra o servidor via broadcast UDP na porta `8889` (`SINC_DISCOVERY` / `SINC_SERVER`), com suporte a fallback manual (`Config.IP_SERVIDOR_MANUAL` ou arquivo `servidor_ip.txt`).
* **Identificação física por MAC + `base.txt`:** Cada estação é identificada pelo endereço MAC da interface de rede vinculada à conexão TCP ativa. O servidor lê o arquivo `base.txt` de forma independente (com hot-reload por `lastModified`) para nomear as pastas de destino como `BANCADA_POSICAO (MAC)`, ex.: `B03_PC01 (10-1F-74-40-F6-59)`.
* **Reconciliação inicial rápida sem hashing prévio:** Na conexão, o cliente envia apenas `(caminho, tamanho, lastModified)` de todos os arquivos. O servidor calcula o diff contra seu registro em memória sem precisar ler arquivos em disco nem calcular SHA-256 de arquivos já sincronizados.
* **Protocolo Half-Duplex anti-deadlock:** Durante a reconciliação, o servidor consome toda a lista até `SINC_LISTA_FIM` antes de responder o diff, evitando deadlock por saturação de buffers TCP quando há milhares de arquivos.
* **Integridade com SHA-256 e gravação atômica:** Arquivos novos/modificados têm seu SHA-256 calculado no upload, são gravados em `.tmp` no servidor e só substituem o destino após validação exata de tamanho e hash.
* **Monitoramento em tempo real com debounce:** O cliente usa `WatchService` (com `ExtendedWatchEventModifier.FILE_TREE` no Windows quando disponível) e um worker de debounce de `1000 ms` com verificação de lock de escrita.
* **Espelhamento de deleções:** Exclusões locais são propagadas tanto na reconciliação inicial (arquivos ausentes na lista do cliente) quanto em tempo real (`SINC_DELETE`).

> [!NOTE]
> **Divergência com `README_SINC.md`:** O arquivo `README_SINC.md` na raiz do repositório descreve nomes e pacotes anteriores (`server_assistente_prova`, `cliente_assistente_prova`, pacotes `serversinc`/`clientesinc` e caminhos relativos `sinc_arquivos\` / `sinc_registro.txt`). Na versão atual (`cliente_assis_prova` e `server_assis_prova`), **todas as classes estão no pacote padrão (default package)**, os artefatos NetBeans geram `cliente_assis_prova.jar` e `server_assis_prova.jar`, e o servidor utiliza caminhos configurados em `Config.java` (`D:\teste`).

---

## 2. Estrutura dos Projetos e Mapa de Classes

Ambos os projetos são configurados como projetos **NetBeans / Apache Ant** (`build.xml`, `nbproject/project.properties`) compilando para **Java 1.8 (`UTF-8`)**, classe principal `Main`, **sem bibliotecas externas**.

```text
Server-Socket/
├── base.txt                        # Cadastro MAC -> Bancada/Posição compartilhado em disco
├── cliente_assis_prova/
│   ├── manifest.mf
│   ├── nbproject/project.properties # main.class=Main, dist.jar=dist/cliente_assis_prova.jar
│   └── src/                        # Pacote padrão (default package)
│       ├── Main.java               # Entry point + Shutdown-Hook
│       ├── Config.java             # Portas, limites, tokens e resolução de ~/Documents
│       ├── BuscaServidor.java      # Resolução de IP (manual -> servidor_ip.txt -> UDP 8889)
│       ├── ClienteSinc.java        # Loop principal, backoff, keep-alive e callbacks do monitor
│       ├── EnviadorArquivos.java   # Protocolo SINC_* (handshake, reconciliação, upload, delete, ping)
│       ├── MonitorArquivos.java    # WatchService (FILE_TREE / recursivo) + Debounce-Worker
│       └── Utils.java              # MAC via socket/interfaces, SHA-256, filtros de ocultos/legíveis
└── server_assis_prova/
    ├── manifest.mf
    ├── nbproject/project.properties # main.class=Main, dist.jar=dist/server_assis_prova.jar
    └── src/                        # Pacote padrão (default package)
        ├── Main.java               # Entry point + Shutdown-Hook
        ├── Config.java             # Portas, D:\teste, caminho de base.txt, semáforo e limites
        ├── ServidorSinc.java       # Sockets TCP :12347 e UDP :8889 + CachedThreadPool
        ├── ManipuladorCliente.java # Handler por cliente (Handshake -> Reconciliação -> Loop)
        ├── GerenciadorArquivos.java# Semáforo de disco, sanitização, escrita atômica .tmp + SHA-256
        ├── MapeamentoBancadas.java # Leitura/hot-reload de base.txt e migração de pastas
        └── RegistroSincronizacao.java # Índice em memória + log append-only sinc_registro.txt
```

### Resumo das Classes

| Projeto | Classe | Responsabilidade Principal |
| :--- | :--- | :--- |
| Cliente | `Main` | Inicializa `ClienteSinc("")`, registra `Shutdown-Hook` e bloqueia em `cliente.iniciar()`. |
| Cliente | `Config` | Constantes de rede, `DEBOUNCE_MS = 1000`, `TAMANHO_BUFFER = 65536`, `TAMANHO_MAXIMO_ARQUIVO = 1 GB` e `getPastaDocumentos(pasta)`. |
| Cliente | `BuscaServidor` | Resolve o IP do servidor por prioridade: `IP_SERVIDOR_MANUAL` $\rightarrow$ `servidor_ip.txt` $\rightarrow$ broadcast UDP `:8889`. |
| Cliente | `ClienteSinc` | Máquina de estados de conexão com backoff `{5, 10, 30, 60}s`, upload inicial, monitoramento e ping a cada `15s`. |
| Cliente | `EnviadorArquivos` | Implementa o protocolo de linha + envio binário. Métodos de I/O de sessão são `synchronized`. |
| Cliente | `MonitorArquivos` | Escuta `ENTRY_CREATE`, `ENTRY_MODIFY`, `ENTRY_DELETE`, aplica filtros e debounce em `ScheduledExecutorService`. |
| Cliente | `Utils` | Extrai MAC do socket ativo (`getMacAddress(Socket)`), calcula SHA-256, lista árvore local e filtra arquivos ocultos/sistema. |
| Servidor | `Main` | Instancia `ServidorSinc`, registra `Shutdown-Hook` e chama `servidor.iniciar()`. |
| Servidor | `Config` | Define portas, `PASTA_ARMAZENAMENTO = "D:\\teste"`, `ARQUIVO_REGISTRO`, `CAMINHO_BASE_TXT`, `MAX_UPLOADS_SIMULTANEOS = 10`. |
| Servidor | `ServidorSinc` | Sobe thread daemon `UDP-Discovery` (`0.0.0.0:8889`) e aceita conexões TCP (`12347`) em `CachedThreadPool`. |
| Servidor | `ManipuladorCliente` | Executa as 3 fases da sessão TCP para um cliente conectado. |
| Servidor | `GerenciadorArquivos` | Controla gravações via `Semaphore(10, true)`, previne path traversal, migra pastas legadas e valida SHA-256 via `.tmp`. |
| Servidor | `MapeamentoBancadas` | Mantém `ConcurrentHashMap<MAC, InfoBancada>` sincronizado com `base.txt` verificando `lastModified`. |
| Servidor | `RegistroSincronizacao` | Mantém estado em memória `MAC -> (caminho -> InfoRegistro)` e persiste em modo append no `sinc_registro.txt`. |

---

## 3. Arquitetura e Fluxo de Comunicação

```mermaid
sequenceDiagram
    autonumber
    participant M as MonitorArquivos (Cliente)
    participant C as ClienteSinc / EnviadorArquivos
    participant S as ServidorSinc / ManipuladorCliente
    participant G as GerenciadorArquivos + Registro

    Note over C,S: Fase 0 — Descoberta (UDP 8889)
    C->>S: Broadcast UDP "SINC_DISCOVERY"
    S-->>C: Resposta UDP "SINC_SERVER" (revela IP do servidor)

    Note over C,S: Fase 1 — Conexão & Handshake (TCP 12347, timeout 120s no servidor)
    C->>S: SINC_HELLO:<MAC>:<VERSAO_PROTOCOLO>
    S-->>C: SINC_OK (ou SINC_REJECT:<motivo>)

    Note over C,S: Fase 2 — Reconciliação Half-Duplex (sem respostas intermediárias)
    C->>S: SINC_LISTA_INICIO
    loop Para cada arquivo local <= 1 GB (não oculto e legível)
        C->>S: SINC_ARQUIVO:<caminhoRelativo>:<tamanho>:<lastModified>
    end
    C->>S: SINC_LISTA_FIM
    S->>G: Verifica registro (tamanho + lastModified ±2s) e deleta ausentes
    loop Para cada arquivo pendente
        S-->>C: SINC_PRECISA:<caminhoRelativo>
    end
    S-->>C: SINC_DIFF_FIM

    Note over C,S: Fase 3 — Uploads do Diff & Monitoramento em Tempo Real (timeout 60s)
    loop Para cada arquivo pendente ou evento do MonitorArquivos
        C->>S: SINC_UPLOAD:<caminho>:<tamanho>:<lastModified>:<sha256>
        S-->>C: SINC_PRONTO (ou SINC_NACK:<motivo>)
        C->>S: [Exatamente <tamanho> bytes brutos em blocos de 64 KB]
        S->>G: Grava .tmp + valida SHA-256 + atomic move + restaura mtime
        S-->>C: SINC_ACK:<caminho> (ou SINC_NACK:falha_integridade)
    end

    opt Evento ENTRY_DELETE estabilizado no cliente
        M->>C: callbackDelecao(path)
        C->>S: SINC_DELETE:<caminhoRelativo>
        S->>G: Remove arquivo/diretório e grava DELETED no registro
        S-->>C: SINC_ACK_DEL:<caminhoRelativo>
    end

    loop A cada 15s na thread principal do cliente
        C->>S: SINC_PING
        S-->>C: SINC_PONG
    end
```

---

## 4. Especificação do Protocolo (`SINC_*`)

### 4.1. Portas de Rede
| Porta | Protocolo | Serviço | Observação |
| :--- | :--- | :--- | :--- |
| **`8889`** | UDP | Descoberta Automática | Servidor escuta em `0.0.0.0:8889` (`setBroadcast(true)`). |
| **`12347`** | TCP | Canal de Sincronização | Conexão persistente por estação; mistura linhas UTF-8 e blocos binários por turno. |

### 4.2. Descoberta do Servidor (`BuscaServidor`)
O cliente determina o IP do servidor seguindo estritamente esta ordem:
1. **`Config.IP_SERVIDOR_MANUAL`**: se não vazio, usa diretamente sem UDP.
2. **Arquivo `servidor_ip.txt`**: se existir no diretório de trabalho atual e for legível, lê a primeira linha.
3. **Broadcast UDP (`8889`)**: envia `"SINC_DISCOVERY"` em até **3 tentativas** (timeout de `2000 ms` por tentativa) simultaneamente para:
   * `Config.BROADCAST_PADRAO_LAB` (`"10.130.79.255"`).
   * O endereço de broadcast de cada `NetworkInterface` ativa (`isUp() && !isLoopback() && !isVirtual()`).
   * `"255.255.255.255"`.
   * Ao receber a string exata `"SINC_SERVER"`, retorna `resposta.getAddress()`.

### 4.3. Dicionário de Mensagens TCP (Porta `12347`)

Todas as mensagens de controle são linhas terminadas por `\n` em **UTF-8**. Caminhos relativos usam sempre `/` como separador.

| Direção | Mensagem | Significado / Regra |
| :--- | :--- | :--- |
| C $\rightarrow$ S | `SINC_HELLO:<mac>:<versao>` | Inicia sessão. `VERSAO_PROTOCOLO` atual é `"1"`. |
| S $\rightarrow$ C | `SINC_OK` | Handshake aceito. |
| S $\rightarrow$ C | `SINC_REJECT:<motivo>` | Rejeita conexão (`protocolo_invalido`, `formato_invalido`, `versao_incompativel`). |
| C $\rightarrow$ S | `SINC_LISTA_INICIO` | Abre fase de reconciliação. |
| C $\rightarrow$ S | `SINC_ARQUIVO:<caminho>:<tam>:<mtime>` | Metadado de arquivo local (`lastModified` em ms). Servidor também aceita fallback antigo onde o último campo é SHA-256 (quando `tam`/`mtime` não são numéricos). |
| C $\rightarrow$ S | `SINC_LISTA_FIM` | Encerra envio da lista; libera o servidor para responder. |
| S $\rightarrow$ C | `SINC_PRECISA:<caminho>` | Solicita envio do arquivo ausente ou divergente no registro. |
| S $\rightarrow$ C | `SINC_DIFF_FIM` | Encerra a lista de arquivos solicitados. |
| C $\rightarrow$ S | `SINC_UPLOAD:<caminho>:<tam>:<mtime>:<sha256>` | Solicita início de transferência binária. Servidor também aceita formato legado de 3 partes `<caminho>:<tam>:<sha256>` (usa timestamp atual do servidor). |
| S $\rightarrow$ C | `SINC_PRONTO` | Autoriza envio imediato dos `<tam>` bytes brutos no socket. |
| C $\rightarrow$ S | `[<tam> bytes]` | Fluxo binário bruto (sem delimitador final; tamanho exato declarado). |
| S $\rightarrow$ C | `SINC_ACK:<caminho>` | Arquivo salvo, hash verificado e registrado em `sinc_registro.txt`. |
| S $\rightarrow$ C | `SINC_NACK:<motivo>` | Rejeição/falha (`formato_invalido`, `tamanho_invalido`, `arquivo_muito_grande`, `falha_integridade`). |
| C $\rightarrow$ S | `SINC_DELETE:<caminho>` | Solicita exclusão de arquivo ou pasta no servidor. |
| S $\rightarrow$ C | `SINC_ACK_DEL:<caminho>` / `SINC_NACK_DEL:<caminho>` | Confirmação ou falha da exclusão. |
| C $\rightarrow$ S | `SINC_PING` | Heartbeat enviado a cada `15_000 ms`. |
| S $\rightarrow$ C | `SINC_PONG` | Resposta imediata do keep-alive. |

> [!IMPORTANT]
> **Acoplamento entre `BufferedReader` e `InputStream` no Servidor:** Em `ManipuladorCliente.java`, `entrada` (`BufferedReader`) e `bytesEntrada` (`socket.getInputStream()`) compartilham o mesmo stream subjacente do socket. Isso **só funciona sem perda de bytes** porque o protocolo é estritamente alternado por turno: o cliente envia `SINC_UPLOAD:...\n` e **bloqueia esperando `SINC_PRONTO`** antes de escrever os bytes binários; assim, o buffer interno do `BufferedReader` esgota exatamente no `\n`. Não é seguro implementar *pipelining* de múltiplos uploads sem substituir o `BufferedReader` por leitura byte-a-byte de cabeçalhos.

---

## 5. Funcionamento Interno Detalhado

### 5.1. Identificação do MAC e Pasta Monitorada (Cliente)
* **Pasta monitorada (`Config.getPastaDocumentos(pasta)`):**
  * Em `Main.java`, é passado `""` (string vazia).
  * Se `pasta` for não vazia, usa `~/Documents\<pasta>` (criando se não existir).
  * Se `pasta` for vazia, tenta `~/Documents`, depois `~/Documentos`, e caso nenhum exista, cria `~/Documents`.
* **Endereço MAC (`Utils.getMacAddress(socket)`):**
  * Após conectar o socket TCP, o cliente usa `socket.getLocalAddress()` $\rightarrow$ `NetworkInterface.getByInetAddress(...)` $\rightarrow$ `getHardwareAddress()`, garantindo que o MAC reportado pertença à placa de rede realmente usada para alcançar o servidor (mesma técnica do `ClienteSemMaven`).
  * Formato enviado: hex maiúsculo separado por hifens (`AA-BB-CC-DD-EE-FF`).
  * Fallback (antes da conexão ou falha na interface): primeira interface ativa não-loopback e não-virtual com MAC de 6 bytes, ou `"00-00-00-00-00-00"`.

### 5.2. Filtragem de Arquivos e Limites (Cliente)
Tanto na varredura inicial (`Utils.listarArquivosComMetadados`) quanto no monitoramento (`MonitorArquivos`) e no upload (`EnviadorArquivos`):
* **Tamanho máximo:** `1_073_741_824` bytes (**1 GB**). Arquivos maiores são ignorados na lista inicial e rejeitados pelo servidor (`SINC_NACK:arquivo_muito_grande`).
* **Critérios de arquivo/diretório ignorado (`Utils.isOculto` & `Utils.isLegivel`):**
  * Nomes iniciados por `.` ou `~$`.
  * Nomes terminados em `.tmp`, `.crdownload` ou `.part`.
  * `file.isHidden()` ou atributos DOS `isHidden()` / `isSystem()` (erros de leitura de atributo DOS por lock exclusivo não marcam o arquivo como oculto).
  * Arquivos ou subárvores sem permissão de leitura (`!Files.isReadable || !canRead`).
  * `MonitorArquivos` também ignora eventos cujo nome termine em `.tmp` ou comece com `~$` ou `.`.

### 5.3. Monitoramento em Tempo Real e Debounce (`MonitorArquivos`)
1. **Estratégia de registro no `WatchService`:**
   * Tenta obter `com.sun.nio.file.ExtendedWatchEventModifier.FILE_TREE` via reflection. No Windows, isso permite monitorar toda a árvore de `Documents` com uma única `WatchKey`.
   * Se `FILE_TREE` falhar/não existir, percorre todas as subpastas válidas (`registrarRecursivo`) e registra novos subdiretórios dinamicamente ao receber `ENTRY_CREATE`.
2. **Thread `WatchService-Monitor`:**
   * Consome `watchService.take()`.
   * Em `ENTRY_CREATE` / `ENTRY_MODIFY` de não-diretórios (não temporários): remove de `deletadosPendentes` e registra `(arquivo -> System.currentTimeMillis())` em `pendentes`, zerando `tentativasPendentes`.
   * Em `ENTRY_DELETE`: remove de `pendentes` e registra em `deletadosPendentes`.
3. **Thread `Debounce-Worker` (`ScheduledExecutorService` a cada `200 ms`):**
   * Envolvida em `try/catch (Throwable)` (`executarProcessamentoSeguro`) para impedir que exceções não tratadas silenciem o executor.
   * **Uploads pendentes:** após `DEBOUNCE_MS` (`1000 ms`) sem novos eventos:
     * Descarta se o arquivo não existir mais ou for oculto.
     * Verifica disponibilidade tentando abrir `Files.newInputStream(arquivo)` (`estaDisponivel`).
     * Se bloqueado por outro processo (ex.: Word/IDE escrevendo): até **25 tentativas** (~5s) adia resetando o timestamp para `agora`; entre **26 e 40 tentativas** espaça em `+500 ms`; após 40 tentativas registra erro no log e prossegue para o callback (onde `EnviadorArquivos.uploadArquivo` ainda tenta calcular SHA-256 até 3 vezes com pausa de `200 ms`).
   * **Deleções pendentes:** após `1000 ms`, confirma `!Files.exists(arquivoDel)` antes de disparar `SINC_DELETE`. Isso evita falsos positivos quando editores salvam arquivos apagando e recriando rapidamente.

### 5.4. Sincronização de Threads no Cliente (`EnviadorArquivos` & `ClienteSinc`)
* Três origens podem acessar o socket TCP no cliente:
  1. Thread principal (`ClienteSinc.iniciar`): envio inicial do diff e loop de `enviarPing()` a cada `15_000 ms`.
  2. `Debounce-Worker` via `aoDetectarAlteracao` $\rightarrow$ `uploadArquivoAbsoluto`.
  3. `Debounce-Worker` via `aoDetectarDelecao` $\rightarrow$ `deletarArquivoAbsoluto`.
* `uploadArquivo`, `deletarArquivo` e `enviarPing` são marcados com **`synchronized`** na instância de `EnviadorArquivos`, garantindo exclusão mútua estrita no stream TCP.
* **Proteção contra truncamento durante leitura (`EnviadorArquivos.uploadArquivo`):** Se um arquivo diminuir de tamanho enquanto está sendo transmitido (`enviado < tamanho`), o cliente preenche os bytes faltantes com `0x00` até atingir exatamente `tamanho`. Isso impede que o servidor fique bloqueado esperando bytes no socket; em seguida, a validação de SHA-256 no servidor detecta a divergência e responde `SINC_NACK:falha_integridade`, preservando a versão anterior no servidor.

### 5.5. Timeouts e Reconexão (Resiliência)
* **Cliente (`ClienteSinc`):**
  * `connect` timeout: `10_000 ms`.
  * `SO_TIMEOUT`: `30_000 ms`.
  * Keep-alive ativo: envia `SINC_PING` a cada `15_000 ms` e exige `SINC_PONG`.
  * Backoff progressivo em falhas (descoberta, conexão ou queda): `{5, 10, 30, 60}` segundos.
  * Qualquer `IOException` nos callbacks do monitor fecha `socketAtual`, interrompendo o loop de ping para acionar nova descoberta + reconexão + reconciliação completa.
* **Servidor (`ManipuladorCliente`):**
  * `SO_TIMEOUT` durante Handshake e Reconciliação: `120_000 ms` (2 minutos).
  * `SO_TIMEOUT` durante o Loop de Uploads: `60_000 ms` (como o cliente envia ping a cada 15s, quedas silenciosas são limpas em até 1 minuto).

---

## 6. Armazenamento, Registro e Mapeamento no Servidor

### 6.1. Configurações e Caminhos Padrão (`server_assis_prova/src/Config.java`)
* **`PASTA_ARMAZENAMENTO`**: `"D:\\teste"`
* **`ARQUIVO_REGISTRO`**: `"D:\\teste\\sinc_registro.txt"`
* **`CAMINHO_BASE_TXT`**: `"C:\\Users\\LAB_01\\Documents\\base.txt"`
* **`MAX_UPLOADS_SIMULTANEOS`**: `10` (controlado por `new Semaphore(10, true)` em `GerenciadorArquivos`)
* **`BUFFER_SIZE`**: `65536` (64 KB)

### 6.2. Mapeamento de Bancadas (`MapeamentoBancadas` & `base.txt`)
* Formato esperado em `base.txt` (linhas vazias e iniciadas com `#` são ignoradas):
  ```text
  MAC|BANCADA|POSICAO|SETOR|TOMBO
  ```
  Exemplo real: `10-1F-74-40-F6-59|B03|PC01|LABORATORIO 01|00000000`
* Ordem de busca de `base.txt`:
  1. `Config.CAMINHO_BASE_TXT` (`C:\Users\LAB_01\Documents\base.txt`)
  2. `~/Documents/base.txt`
  3. `./base.txt` (diretório de execução)
* **Recarga automática:** Verifica `arquivo.lastModified()` antes de resolver cada pasta e recarrega se houver alteração em disco.
* **Nomenclatura da pasta da estação (`InfoBancada.getNomePasta()`):**
  * Com `bancada` e `posicao`: `B03_PC01 (10-1F-74-40-F6-59)` (caracteres `\ / : * ? " < > |` substituídos por `_`).
  * Apenas `bancada`: `B03 (10-1F-74-40-F6-59)`.
  * MAC não cadastrado no `base.txt`: `<MAC>` normalizado (hifens, maiúsculo).
* **Migração automática de pastas (`GerenciadorArquivos.obterPastaEstacao`):**
  * Se a pasta formatada ainda não existe no disco:
    1. Procura pasta legada nomeada apenas com `<MAC>` e a move para o novo nome.
    2. Caso não haja pasta legada exata, busca em `PASTA_ARMAZENAMENTO` qualquer diretório com padrão `*<MAC>*` (ex.: quando a máquina mudou de `B01_PC01` para `B01_PC02` no `base.txt`) e renomeia automaticamente via `Files.move`.

### 6.3. Segurança e Atomicidade em Disco (`GerenciadorArquivos`)
* **Anti-Path Traversal (`sanitizar`):** Rejeita caminhos nulos/vazios, absolutos ou que contenham componentes `..`. Após resolver contra `pastaEstacao`, confirma `destino.startsWith(pastaBase)`.
* **Gravação atômica:**
  1. Escreve os bytes recebidos em `<destino>.tmp` (`CREATE`, `TRUNCATE_EXISTING`) enquanto alimenta o `MessageDigest("SHA-256")`.
  2. Confere `totalLido == tamanho` e `sha256Calculado.equalsIgnoreCase(sha256Esperado)`.
  3. Se falhar, remove o `.tmp` e mantém intacta eventual versão anterior de `destino`.
  4. Move `.tmp` $\rightarrow$ `destino` com `REPLACE_EXISTING` + `ATOMIC_MOVE` (com fallback sem `ATOMIC_MOVE`).
  5. Restaura a data de modificação original via `Files.setLastModifiedTime(destino, FileTime.fromMillis(lastModified))`.
* **Deleção (`deletar`):** Remove arquivo único ou, se for diretório, percorre recursivamente com `Files.walkFileTree` removendo arquivos e subpastas.

### 6.4. Registro Persistente (`RegistroSincronizacao` / `sinc_registro.txt`)
* Estrutura em memória: `ConcurrentHashMap<String, ConcurrentHashMap<String, InfoRegistro>>` (`MAC -> caminhoRelativo -> {tamanho, lastModified, sha256}`).
* Persistência **append-only** (serializada por `lockSalvar`) no arquivo `D:\teste\sinc_registro.txt`:
  * **Upload bem-sucedido:** `MAC|caminhoRelativo|tamanho|lastModified|sha256`
  * **Deleção:** `MAC|caminhoRelativo|-1|-1|DELETED` (em memória remove a entrada exata e também quaisquer chaves iniciadas por `<caminhoRelativo>/` para cobrir deleção de diretórios).
  * **Compatibilidade legada:** Ao carregar o arquivo, também aceita linhas antigas de 3 colunas (`MAC|caminhoRelativo|sha256`, armazenando `tamanho = -1`, `lastModified = -1`).
* **Critério de arquivo já sincronizado (`jaSincronizado`):**
  ```java
  info.tamanho == tamanho && Math.abs(info.lastModified - lastModified) <= 2000
  ```
  (Tolerância de `2000 ms` para compensar diferenças de granularidade entre sistemas de arquivos).

---

## 7. Compilação e Execução

Como todas as classes estão no pacote padrão (default package) e os projetos usam estrutura NetBeans/Ant:

### Via Ant / NetBeans
* Abrir `cliente_assis_prova` ou `server_assis_prova` no NetBeans (ou rodar `ant jar` em cada pasta).
* Artefatos gerados (conforme `nbproject/project.properties`):
  * `cliente_assis_prova/dist/cliente_assis_prova.jar` (`Main-Class: Main`)
  * `server_assis_prova/dist/server_assis_prova.jar` (`Main-Class: Main`)

### Via `javac` / `java` direto (JDK 8+)
* **Servidor:**
  ```bat
  cd server_assis_prova
  mkdir build\classes 2>nul
  javac -encoding UTF-8 -d build\classes src\*.java
  java -cp build\classes Main
  ```
* **Cliente:**
  ```bat
  cd cliente_assis_prova
  mkdir build\classes 2>nul
  javac -encoding UTF-8 -d build\classes src\*.java
  java -cp build\classes Main
  ```

> [!WARNING]
> Antes de rodar o servidor em uma máquina diferente da de desenvolvimento, verifique `server_assis_prova/src/Config.java`: `PASTA_ARMAZENAMENTO` (`D:\teste`), `ARQUIVO_REGISTRO` (`D:\teste\sinc_registro.txt`) e `CAMINHO_BASE_TXT` (`C:\Users\LAB_01\Documents\base.txt`) estão hardcoded. Se a unidade `D:\` não existir, `Files.createDirectories(pastaBase)` lançará `IOException` na inicialização.

---

## 8. Limitações Conhecidas e Pontos de Atenção para IAs

Ao realizar manutenção, depuração ou extensão destes módulos, considere os seguintes comportamentos já presentes no código:

1. **Sincronização estritamente unidirecional:** Alterações ou deleções feitas manualmente na pasta de destino do servidor (`D:\teste\...`) **não** são propagadas de volta para o cliente e **não** atualizam `sinc_registro.txt` automaticamente (o servidor continuará considerando que o arquivo está sincronizado se constar no registro).
2. **Critério de diff sem hash na reconciliação:** Se um arquivo for modificado offline mantendo exatamente o mesmo tamanho em bytes e com `lastModified` dentro da margem de $\pm 2\text{s}$ do último registro, a reconciliação inicial o considerará sincronizado.
3. **Pastas copiadas/movidas com conteúdo pré-existente em tempo real:** Em `MonitorArquivos.loopEventos()`, eventos em que `Files.isDirectory(caminhoAbsoluto)` é verdadeiro são ignorados no modo `FILE_TREE` (linha 155), e no modo fallback apenas registram o `WatchKey` da subpasta sem varrer os arquivos internos já existentes. Caso uma pasta inteira cheia de arquivos seja colada de uma vez na pasta monitorada e o SO emita evento apenas para o diretório pai, esses arquivos serão sincronizados na próxima modificação ou reconexão (reconciliação completa).
4. **Crescimento do `sinc_registro.txt`:** O arquivo de registro é estritamente *append-only* e não possui compactação automática; em execuções muito longas com alta rotatividade de arquivos, ele cresce continuamente, embora o estado em memória seja consolidado na inicialização.
5. **Consistência da chave `mac` entre `RegistroSincronizacao` e `GerenciadorArquivos`:** `ManipuladorCliente` usa a string `mac` exata enviada no `SINC_HELLO` para indexar `RegistroSincronizacao`, enquanto `MapeamentoBancadas` normaliza com `trim().replace(':', '-').toUpperCase()`. O cliente Java atual já envia normalizado (`XX-XX-XX-XX-XX-XX`), mas qualquer outro cliente deve seguir exatamente esse formato para evitar dessincronização entre o registro e o nome da pasta.
6. **Constante `Config.TIMEOUT_DESCOBERTA_MS` não utilizada no cliente:** `cliente_assis_prova/src/Config.java` declara `TIMEOUT_DESCOBERTA_MS = 5000`, mas `BuscaServidor.java` usa o valor literal `2000` (`socket.setSoTimeout(2000)`) por tentativa (até 3 tentativas).
7. **Encerramento limpo (`ClienteSinc.parar()`):** `parar()` altera `rodando = false` e interrompe o `MonitorArquivos`, mas não fecha `socketAtual`, de modo que o loop principal de keep-alive pode levar até `15s` (`Thread.sleep`) para sair se o processo não encerrar imediatamente.
8. **Sem criptografia ou autenticação forte:** O tráfego TCP/UDP ocorre em texto claro (assumindo LAN isolada de laboratório), validando apenas `VERSAO_PROTOCOLO = "1"`.
