# uberhub-profile-service

Microsserviço responsável pela gestão de **perfis profissionais de mentores**, **fluxo de aprovação administrativa** e **catálogo de tags de especialização** da plataforma **UberHub Mentorias** (IFTM / UberHub).

- **URL Base (Produção / Render):** `https://uberhub-profile-service.onrender.com`
- **URL Base (Local):** `http://localhost:8082`
- **Porta padrão:** `8082`
- **Banco MongoDB:** `uberhub_profile` (coleções: `perfis` e `tags`)

> **Nota (Render Free):** após 15 minutos sem requisições, a instância entra em modo de hibernação e a primeira chamada pode levar ~30–50 segundos para responder; as chamadas seguintes respondem normalmente.
>
> Todos os endpoints abaixo aceitam o caminho **com ou sem** o prefixo `/api/v1` (compatível com chamadas diretas entre microsserviços ou via API Gateway `:8080`). Nos exemplos abaixo, substitua `http://localhost:8082` por `https://uberhub-profile-service.onrender.com` para testar diretamente no ambiente publicado.

---

## 1. Descrição do Projeto

### Problema
No ecossistema de inovação UberHub, profissionais e estudantes em busca de orientação de carreira têm dificuldade para encontrar mentores compatíveis com suas áreas de interesse, enquanto mentores voluntários dependem de indicações informais que não escalam.

### Objetivo
A plataforma **UberHub Mentorias** conecta mentorados a mentores por meio de vouchers, perfis validados e matchmaking por tags de especialização. Dentro dessa arquitetura, o **`uberhub-profile-service`** é a fonte da verdade para os **perfis de mentores** e para a **taxonomia oficial de tags** usada no matchmaking.

### Principais Funcionalidades
- Cadastro de perfil de mentor (iniciando em status `PENDING`) com prevenção de duplicidade por `mentorId`.
- Atualização parcial do perfil do mentor (`miniBio`, `areas`, `schedulingLink`) preservando o status de aprovação.
- Consulta de perfis individuais e listagem filtrável de mentores aprovados (`status`, `area`, paginação `limit`/`offset`) para o `mentorship-service`.
- Fluxo administrativo de moderação: listagem de mentores pendentes e aprovação (`APPROVED`) ou reprovação (`REJECTED`) com auditoria (`approvedAt` e `approvedBy`).
- CRUD completo de **tags de especialização**, com carga inicial automática (*seeder*) das categorias padrão da plataforma.
- Validação opcional de identidade via Firebase ID Token (`GET /api/profile/me`).

---

## 2. Requisitos do Sistema

### Requisitos Funcionais (RF)
| ID | Requisito |
| :--- | :--- |
| **RF01** | Permitir que um usuário autenticado crie seu perfil profissional de mentor (`miniBio`, `areas`, `schedulingLink`), nascendo com status `PENDING`. |
| **RF02** | Impedir a criação de múltiplos perfis para o mesmo `mentorId` (retornando erro `400 profile_already_exists`). |
| **RF03** | Permitir que o mentor atualize seus dados profissionais mantendo o status atual de aprovação. |
| **RF04** | Permitir consultar o perfil de um mentor específico pelo `mentorId`. |
| **RF05** | Disponibilizar listagem de mentores com filtros por `status`, `area` (tag) e paginação (`limit`, `offset`) para consumo pelo `mentorship-service`. |
| **RF06** | Permitir que administradores listem perfis pendentes e atualizem o status para `APPROVED` ou `REJECTED`, registrando data e responsável (`approvedAt`, `approvedBy`). |
| **RF07** | Disponibilizar consulta pública de tags de especialização (com filtro opcional por `category`) e CRUD administrativo (`POST`, `PUT`, `DELETE`). |
| **RF08** | Disponibilizar endpoint de verificação de saúde (`GET /api/v1/profiles/health`). |

### Requisitos Não Funcionais (RNF)
| ID | Requisito |
| :--- | :--- |
| **RNF01 — Segurança** | Autenticação stateless via JWT (HMAC-SHA256 compartilhado com o `auth-service`) e controle de acesso baseado em papéis (`ROLE_MENTEE`, `ROLE_MENTOR`, `ROLE_ADMIN`). |
| **RNF02 — Isolamento de Dados** | Banco MongoDB dedicado (`uberhub_profile`), sem acesso direto às bases dos demais microsserviços. |
| **RNF03 — Padronização de Erros** | Respostas de erro estruturadas no contrato `ApiError` (`status`, `error`, `message`, `path`, `timestamp`) via `GlobalExceptionHandler`. |
| **RNF04 — Portabilidade** | Empacotamento em container Docker (multi-stage build, Java 21) com configuração 100% externalizada por variáveis de ambiente. |
| **RNF05 — Compatibilidade de Rotas** | Suporte simultâneo a rotas com prefixo `/api/v1` (via API Gateway) e sem prefixo (chamadas diretas internas). |

---

## 3. Arquitetura e Tecnologias

### Stack Tecnológica
| Camada | Tecnologia |
| :--- | :--- |
| **Linguagem & Runtime** | Java 21 (Eclipse Temurin) |
| **Framework** | Spring Boot 4.1.2 (Web MVC, Security, Validation, Actuator) |
| **Persistência** | Spring Data MongoDB (MongoDB 7 / MongoDB Atlas) |
| **Autenticação** | JWT HS256 (`JwtAuthFilter`) + Firebase Admin SDK 9.7.0 (opcional) |
| **Build & Container** | Maven 3.9 + Docker (multi-stage) |

### Organização dos Componentes
```text
src/main/java/br/edu/iftm/uberhub_mentorias_profile_service/
├── config/       # SecurityConfig, JwtAuthFilter, FirebaseConfig, TagDataSeeder
├── controller/   # ProfileController, TagController, IdentityController (camada HTTP)
├── dto/          # ApiError (contrato padronizado de erros)
├── exception/    # GlobalExceptionHandler
├── model/        # Documentos MongoDB (Profile, Tag) e VerifiedIdentity
├── port/         # FirebaseIdentityVerifier (porta de integração)
├── repository/   # ProfileRepository, TagRepository (Spring Data MongoDB)
└── service/      # ProfileService, TagService, FirebaseIdentityVerifierAdapter (regras de negócio)
```

---

## 4. Modelagem do Sistema

### 4.1 Arquitetura e Integração entre Serviços
```mermaid
flowchart LR
    Apps["Apps Mobile (Mentorado / Mentor / Admin)"] -->|HTTPS + JWT| GW["API Gateway :8080"]
    GW -->|/api/v1/profiles/** e /api/v1/tags/**| PR["uberhub-profile-service :8082"]
    MS["mentorship-service :8084"] -->|GET /profiles/mentors?status=APPROVED| PR
    AD["admin-service :8085"] -->|GET / PUT status do mentor| PR
    PR --- DB[("MongoDB: uberhub_profile\n(perfis, tags)")]
    PR -.->|Opcional: /api/profile/me| FB["Firebase Auth"]
```

### 4.2 Fluxo de Cadastro, Aprovação e Matchmaking de Mentor
```mermaid
sequenceDiagram
    actor Mentor as Mentor (App)
    actor Admin as Administrador (admin-service)
    participant Profile as uberhub-profile-service
    participant Mentorship as mentorship-service

    Mentor->>Profile: POST /api/v1/profiles/mentor (JWT)
    Profile-->>Mentor: 201 Created (status = PENDING)

    Admin->>Profile: GET /api/v1/profiles/mentors/pending (JWT ADMIN)
    Profile-->>Admin: 200 OK [perfis pendentes]

    Admin->>Profile: PUT /api/v1/profiles/mentor/{mentorId}/status {status: APPROVED}
    Profile-->>Admin: 200 OK (status = APPROVED, approvedAt, approvedBy)

    Mentorship->>Profile: GET /api/v1/profiles/mentors?status=APPROVED&area=Java
    Profile-->>Mentorship: 200 OK [mentores aprovados]
```

### 4.3 Modelagem de Dados (MongoDB)
```mermaid
erDiagram
    PERFIS {
        string id PK "ObjectId"
        string mentorId UK "ID do usuario no auth-service"
        string nome
        string email
        string miniBio
        list areas "Lista de nomes de tags"
        string schedulingLink
        string status "PENDING | APPROVED | REJECTED"
        datetime approvedAt
        string approvedBy
        datetime createdAt
        datetime updatedAt
    }

    TAGS {
        string id PK "ObjectId"
        string name UK "Nome unico da especializacao"
        string category "Categoria da tag"
    }

    PERFIS }o--o{ TAGS : "referencia por nome em areas"
```

---

## 5. Funcionalidades Implementadas e Endpoints

### Resumo dos Endpoints

#### Perfis de Mentor
| Método | Rota | Acesso (`SECURITY_JWT_ENFORCE=true`) | Consumidores |
| :--- | :--- | :--- | :--- |
| `POST` | `/api/v1/profiles/mentor` | `MENTEE` / `MENTOR` / `ADMIN` | App Mentor |
| `PUT` | `/api/v1/profiles/mentor` | `MENTOR` / `ADMIN` | App Mentor |
| `GET` | `/api/v1/profiles/mentor/{mentorId}` | Autenticado | App Mentor, App Mentorado, `admin-service` |
| `GET` | `/api/v1/profiles/mentors` | Autenticado | **`mentorship-service`** |
| `GET` | `/api/v1/profiles/mentors/pending` | `ADMIN` | App Administrador |
| `PUT` | `/api/v1/profiles/mentor/{mentorId}/status` | `ADMIN` | **`admin-service`**, App Administrador |
| `GET` | `/api/v1/profiles/health` | Público | Gateway / Monitoramento |

#### Tags de Especialização
| Método | Rota | Acesso (`SECURITY_JWT_ENFORCE=true`) | Consumidores |
| :--- | :--- | :--- | :--- |
| `GET` | `/api/v1/tags` | Público | Apps Mobile / Admin |
| `POST` | `/api/v1/tags` | `ADMIN` | App Administrador |
| `PUT` | `/api/v1/tags/{id}` | `ADMIN` | App Administrador |
| `DELETE` | `/api/v1/tags/{id}` | `ADMIN` | App Administrador |

#### Identidade (Firebase)
| Método | Rota | Acesso | Descrição |
| :--- | :--- | :--- | :--- |
| `GET` | `/api/profile/me` | Firebase ID Token | Valida ID Token do Firebase (`FIREBASE_ENABLED=true`) |

---

### Exemplos de Consumo (Endpoint por Endpoint)

#### 1. Health Check
`GET /api/v1/profiles/health`

```bash
curl -X GET "http://localhost:8082/api/v1/profiles/health"
```

**Resposta (`200 OK`):**
```json
{
  "status": "UP",
  "service": "uberhub-profile-service"
}
```

#### 2. Criar Perfil de Mentor
`POST /api/v1/profiles/mentor`

Cria o perfil de mentor com `status = "PENDING"`. Se `mentorId` não for enviado no body, ele é preenchido automaticamente a partir do JWT.

```bash
curl -X POST "http://localhost:8082/api/v1/profiles/mentor" \
  -H "Authorization: Bearer <SEU_JWT>" \
  -H "Content-Type: application/json" \
  -d '{
    "mentorId": "673b8f9a1234567890abcdef",
    "nome": "Arthur Santana",
    "email": "arthur@estudante.iftm.edu.br",
    "miniBio": "Desenvolvedor Backend Java com experiência em microsserviços.",
    "areas": ["Java", "Spring Boot", "MongoDB"],
    "schedulingLink": "https://calendly.com/arthur-mentoria"
  }'
```

**Resposta (`201 Created`):**
```json
{
  "id": "673b91001234567890abcdef",
  "mentorId": "673b8f9a1234567890abcdef",
  "nome": "Arthur Santana",
  "email": "arthur@estudante.iftm.edu.br",
  "miniBio": "Desenvolvedor Backend Java com experiência em microsserviços.",
  "areas": ["Java", "Spring Boot", "MongoDB"],
  "schedulingLink": "https://calendly.com/arthur-mentoria",
  "status": "PENDING",
  "approvedAt": null,
  "approvedBy": null,
  "createdAt": "2026-12-03T14:00:00Z",
  "updatedAt": "2026-12-03T14:00:00Z"
}
```
*(Se já existir perfil para o mesmo `mentorId`, retorna `400 Bad Request` com `error: "profile_already_exists"`.)*

#### 3. Atualizar Perfil de Mentor
`PUT /api/v1/profiles/mentor`

Atualiza apenas os campos enviados (`miniBio`, `areas`, `schedulingLink`), mantendo o `status` atual. O `mentorId` pode vir no query param `?mentorId=...`, no body ou do JWT.

```bash
curl -X PUT "http://localhost:8082/api/v1/profiles/mentor?mentorId=673b8f9a1234567890abcdef" \
  -H "Authorization: Bearer <SEU_JWT>" \
  -H "Content-Type: application/json" \
  -d '{
    "miniBio": "Especialista em Java, Spring Boot e Arquitetura de Microsserviços.",
    "areas": ["Java", "Spring Boot", "Arquitetura de Software"],
    "schedulingLink": "https://calendly.com/arthur-novo"
  }'
```

**Resposta (`200 OK`):**
```json
{
  "id": "673b91001234567890abcdef",
  "mentorId": "673b8f9a1234567890abcdef",
  "nome": "Arthur Santana",
  "email": "arthur@estudante.iftm.edu.br",
  "miniBio": "Especialista em Java, Spring Boot e Arquitetura de Microsserviços.",
  "areas": ["Java", "Spring Boot", "Arquitetura de Software"],
  "schedulingLink": "https://calendly.com/arthur-novo",
  "status": "APPROVED",
  "approvedAt": "2026-12-03T15:00:00Z",
  "approvedBy": "admin@iftm.edu.br",
  "createdAt": "2026-12-03T14:00:00Z",
  "updatedAt": "2026-12-03T16:10:00Z"
}
```

#### 4. Buscar Perfil por `mentorId`
`GET /api/v1/profiles/mentor/{mentorId}`

```bash
curl -X GET "http://localhost:8082/api/v1/profiles/mentor/673b8f9a1234567890abcdef" \
  -H "Authorization: Bearer <SEU_JWT>"
```

**Resposta (`200 OK`):**
```json
{
  "id": "673b91001234567890abcdef",
  "mentorId": "673b8f9a1234567890abcdef",
  "nome": "Arthur Santana",
  "email": "arthur@estudante.iftm.edu.br",
  "miniBio": "Desenvolvedor Backend Java com experiência em microsserviços.",
  "areas": ["Java", "Spring Boot", "MongoDB"],
  "schedulingLink": "https://calendly.com/arthur-mentoria",
  "status": "APPROVED",
  "approvedAt": "2026-12-03T15:00:00Z",
  "approvedBy": "admin@iftm.edu.br",
  "createdAt": "2026-12-03T14:00:00Z",
  "updatedAt": "2026-12-03T15:00:00Z"
}
```
*(Se não existir, retorna `404 Not Found` com `error: "profile_not_found"`.)*

#### 5. Listar Mentores com Filtros *(usado pelo `mentorship-service`)*
`GET /api/v1/profiles/mentors?status=APPROVED&area=Java&limit=20&offset=0`

Todos os query params são opcionais (`limit` padrão `20`, `offset` padrão `0`).

```bash
curl -X GET "http://localhost:8082/api/v1/profiles/mentors?status=APPROVED&area=Java&limit=20&offset=0" \
  -H "Authorization: Bearer <SEU_JWT>"
```

**Resposta (`200 OK`):**
```json
[
  {
    "id": "673b91001234567890abcdef",
    "mentorId": "673b8f9a1234567890abcdef",
    "nome": "Arthur Santana",
    "email": "arthur@estudante.iftm.edu.br",
    "miniBio": "Desenvolvedor Backend Java com experiência em microsserviços.",
    "areas": ["Java", "Spring Boot", "MongoDB"],
    "schedulingLink": "https://calendly.com/arthur-mentoria",
    "status": "APPROVED",
    "approvedAt": "2026-12-03T15:00:00Z",
    "approvedBy": "admin@iftm.edu.br",
    "createdAt": "2026-12-03T14:00:00Z",
    "updatedAt": "2026-12-03T15:00:00Z"
  }
]
```

#### 6. Listar Mentores Pendentes de Aprovação
`GET /api/v1/profiles/mentors/pending`

```bash
curl -X GET "http://localhost:8082/api/v1/profiles/mentors/pending" \
  -H "Authorization: Bearer <JWT_ADMIN>"
```

**Resposta (`200 OK`):** Lista JSON de perfis com `"status": "PENDING"`.

#### 7. Aprovar ou Reprovar Mentor *(usado pelo `admin-service`)*
`PUT /api/v1/profiles/mentor/{mentorId}/status`

Valores aceitos em `status`: `"APPROVED"`, `"REJECTED"` ou `"PENDING"`.

```bash
curl -X PUT "http://localhost:8082/api/v1/profiles/mentor/673b8f9a1234567890abcdef/status" \
  -H "Authorization: Bearer <JWT_ADMIN>" \
  -H "Content-Type: application/json" \
  -d '{
    "status": "APPROVED",
    "approvedBy": "admin@iftm.edu.br"
  }'
```

**Resposta (`200 OK`):**
```json
{
  "id": "673b91001234567890abcdef",
  "mentorId": "673b8f9a1234567890abcdef",
  "status": "APPROVED",
  "approvedAt": "2026-12-03T15:00:00Z",
  "approvedBy": "admin@iftm.edu.br",
  "updatedAt": "2026-12-03T15:00:00Z"
}
```

#### 8. Listar Tags de Especialização
`GET /api/v1/tags` *(aceita filtro opcional `?category=...`)*

```bash
curl -X GET "http://localhost:8082/api/v1/tags?category=Tecnologia"
```

**Resposta (`200 OK`):**
```json
[
  {
    "id": "673b92001234567890abcdef",
    "name": "Java",
    "category": "Tecnologia"
  },
  {
    "id": "673b92011234567890abcdef",
    "name": "Spring Boot",
    "category": "Tecnologia"
  }
]
```

#### 9. Criar Tag de Especialização
`POST /api/v1/tags`

```bash
curl -X POST "http://localhost:8082/api/v1/tags" \
  -H "Authorization: Bearer <JWT_ADMIN>" \
  -H "Content-Type: application/json" \
  -d '{
    "name": "Kubernetes",
    "category": "Tecnologia"
  }'
```

**Resposta (`201 Created`):**
```json
{
  "id": "673b93001234567890abcdef",
  "name": "Kubernetes",
  "category": "Tecnologia"
}
```

#### 10. Atualizar Tag de Especialização
`PUT /api/v1/tags/{id}`

```bash
curl -X PUT "http://localhost:8082/api/v1/tags/673b93001234567890abcdef" \
  -H "Authorization: Bearer <JWT_ADMIN>" \
  -H "Content-Type: application/json" \
  -d '{
    "name": "Kubernetes & Docker",
    "category": "Tecnologia"
  }'
```

**Resposta (`200 OK`):** Objeto da tag atualizada.

#### 11. Remover Tag de Especialização
`DELETE /api/v1/tags/{id}`

```bash
curl -X DELETE "http://localhost:8082/api/v1/tags/673b93001234567890abcdef" \
  -H "Authorization: Bearer <JWT_ADMIN>"
```

**Resposta (`204 No Content`):** Corpo vazio.

#### 12. Validar Identidade Firebase
`GET /api/profile/me`

```bash
curl -X GET "http://localhost:8082/api/profile/me" \
  -H "Authorization: Bearer <FIREBASE_ID_TOKEN>"
```

#### Formato Padrão de Erros (`ApiError`)
```json
{
  "status": 400,
  "error": "profile_already_exists",
  "message": "Já existe um perfil de mentor cadastrado para este usuário.",
  "path": "/api/v1/profiles/mentor",
  "timestamp": "2026-12-03T17:30:00Z"
}
```
Códigos de erro: `profile_already_exists` (`400`), `profile_not_found` (`404`), `tag_already_exists` (`400`), `tag_not_found` (`404`), `tag_name_required` (`400`), `invalid_status` (`400`).

---

## 6. Configuração e Execução

### Variáveis de Ambiente
| Variável | Obrigatória | Padrão local | Descrição |
| :--- | :---: | :--- | :--- |
| `PORT` | Não | `8082` | Porta HTTP do serviço |
| `MONGODB_URI` | Sim (prod) | `mongodb://localhost:27017/uberhub_profile` | Connection string do MongoDB / Atlas |
| `JWT_SECRET` | Sim (prod) | *(dev default)* | Mesmo segredo HMAC-SHA256 usado no `auth-service` |
| `SECURITY_JWT_ENFORCE` | Não | `false` | `false` libera testes locais; `true` exige JWT + RBAC (`ROLE_ADMIN`, `ROLE_MENTOR`, `ROLE_MENTEE`) |
| `FIREBASE_ENABLED` | Não | `false` | Ativa validação de Firebase ID Token em `GET /api/profile/me` |
| `GOOGLE_APPLICATION_CREDENTIALS` | Só se `FIREBASE_ENABLED=true` | — | Caminho do JSON da conta de serviço do Firebase |
| `PROFILE_SEED_TAGS` | Não | `true` | Popula automaticamente as tags iniciais se a coleção `tags` estiver vazia |

### Execução Local (JDK 21)
```powershell
# Windows (PowerShell)
.\mvnw.cmd spring-boot:run

# Linux / macOS
./mvnw spring-boot:run
```

### Execução com Docker
```powershell
docker build -t uberhub-profile-service .
docker run -p 8082:8082 `
  -e MONGODB_URI="mongodb+srv://<usuario>:<senha>@<cluster>/uberhub_profile" `
  -e JWT_SECRET="<seu-segredo-minimo-32-caracteres>" `
  uberhub-profile-service
```
