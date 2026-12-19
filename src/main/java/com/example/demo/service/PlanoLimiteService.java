package com.example.demo.service;

import com.example.demo.enums.PlanoEnum;
import com.example.demo.exception.ForaDoPlanoException;
import com.example.demo.model.Assinatura;
import com.example.demo.repository.AssinaturaRepository;
import com.example.demo.repository.DentistaRepository;
import com.example.demo.repository.UserRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * Travas de capacidade e de módulo por plano. Teste grátis e cortesia não têm trava; nos demais estados vale o
 * plano contratado (os estados bloqueados já param antes, com 402).
 */
@Service
public class PlanoLimiteService {

    static final String MSG_ESTOQUE = "O controle de estoque faz parte do plano Pro. Mude de plano para usar este recurso.";
    static final String MSG_GOOGLE = "A integração com o Google Agenda faz parte do plano Pro. Mude de plano para usar este recurso.";
    private static final Set<String> GOOGLE_LIBERADAS = Set.of("GET /api/google-calendar/status",
            "GET /api/google-calendar/conexoes", "POST /api/google-calendar/desconectar");
    static final String MSG_ASAAS_FINANCEIRO = "A cobrança de pacientes pelo Asaas faz parte do plano Pro. Mude de plano para usar este recurso.";
    static final String MSG_NOTA_FISCAL = "A emissão de notas fiscais pelo Asaas faz parte do plano Pro. Mude de plano para usar este recurso.";
    static final String MSG_RELATORIOS = "Os relatórios avançados fazem parte do plano Pro. Mude de plano para usar este recurso.";
    /** Todo relatório nasce avançado. Estes abrem no Start, no modo resumido (o RelatorioService recusa o que for avançado). */
    private static final Set<String> RELATORIOS_LIBERADOS = Set.of("/api/relatorios/faturamento", "/api/relatorios/inadimplencia");
    private static final Set<String> ASAAS_FINANCEIRO_LIBERADAS = Set.of("GET /api/financeiro/asaas/status",
            "POST /api/financeiro/asaas/desconectar");

    @Autowired
    private AssinaturaRepository assinaturaRepository;
    @Autowired
    private DentistaRepository dentistaRepository;
    @Autowired
    private UserRepository userRepository;
    @Autowired
    private RelogioAssinatura relogio;

    /** Plano cujas travas valem agora; nulo = sem trava (teste grátis, cortesia ou clínica sem assinatura). */
    public PlanoEnum planoComLimites(Assinatura assinatura) {
        if (assinatura == null || assinatura.statusEfetivo(relogio.hoje()).semLimites()) {
            return null;
        }
        return assinatura.getPlano();
    }

    public PlanoEnum planoComLimites(String clinicaId) {
        return planoComLimites(assinaturaRepository.findByClinicaId(clinicaId).orElse(null));
    }

    public void exigirVagaDentista(String clinicaId) {
        PlanoEnum plano = planoComLimites(clinicaId);
        Integer limite = plano == null ? null : plano.limiteDentistas();
        if (limite != null && dentistaRepository.countByClinicaIdAndAtivoTrue(clinicaId) >= limite) {
            throw new ForaDoPlanoException("O plano " + plano.nome() + " permite até "
                    + quantidade(limite, "dentista ativo", "dentistas ativos") + sugestao(plano));
        }
    }

    /** Conta todo login ativo da clínica, inclusive o convite ainda não aceito (a vaga já está reservada). */
    public void exigirVagaUsuario(String clinicaId) {
        PlanoEnum plano = planoComLimites(clinicaId);
        Integer limite = plano == null ? null : plano.limiteUsuarios();
        if (limite != null && userRepository.countByClinicaIdAndAtivoTrue(clinicaId) >= limite) {
            throw new ForaDoPlanoException("O plano " + plano.nome() + " permite até "
                    + quantidade(limite, "usuário ativo", "usuários ativos") + sugestao(plano));
        }
    }

    /** Mensagem do 403 quando a rota é de um módulo fora do plano; nulo quando está liberada. */
    public String moduloBloqueado(Assinatura assinatura, String caminho, String metodo) {
        PlanoEnum plano = planoComLimites(assinatura);
        if (plano == null) {
            return null;
        }
        if (!plano.estoque() && dentro(caminho, "/api/estoque")) {
            return MSG_ESTOQUE;
        }
        // Ver a situação e desconectar continuam liberados: quem mudou de plano precisa enxergar e encerrar a conexão
        if (!plano.googleAgenda() && dentro(caminho, "/api/google-calendar") && !GOOGLE_LIBERADAS.contains(metodo + " " + caminho)) {
            return MSG_GOOGLE;
        }
        if (!plano.notaFiscal() && (dentro(caminho, "/api/financeiro/asaas/fiscal") || dentro(caminho, "/api/financeiro/asaas/notas"))) {
            return MSG_NOTA_FISCAL;
        }
        // Igual ao Google: quem rebaixou para o Start ainda vê a conexão e consegue apagar a chave guardada
        if (!plano.asaasFinanceiro() && dentro(caminho, "/api/financeiro/asaas")
                && !ASAAS_FINANCEIRO_LIBERADAS.contains(metodo + " " + caminho)) {
            return MSG_ASAAS_FINANCEIRO;
        }
        if (!plano.relatoriosAvancados() && dentro(caminho, "/api/relatorios") && !RELATORIOS_LIBERADOS.contains(caminho)) {
            return MSG_RELATORIOS;
        }
        return null;
    }

    /** false = relatórios só no modo resumido (Start). Teste grátis e cortesia veem tudo. */
    public boolean relatoriosAvancados(String clinicaId) {
        PlanoEnum plano = planoComLimites(clinicaId);
        return plano == null || plano.relatoriosAvancados();
    }

    /** Antes de contratar um plano menor: os cadastros ativos precisam caber nele. */
    public void validarMudancaDePlano(String clinicaId, PlanoEnum novo) {
        boolean dentistasCabem = novo.limiteDentistas() == null
                || dentistaRepository.countByClinicaIdAndAtivoTrue(clinicaId) <= novo.limiteDentistas();
        boolean usuariosCabem = novo.limiteUsuarios() == null
                || userRepository.countByClinicaIdAndAtivoTrue(clinicaId) <= novo.limiteUsuarios();
        if (!dentistasCabem || !usuariosCabem) {
            List<String> limites = new ArrayList<>();
            if (novo.limiteDentistas() != null) {
                limites.add(quantidade(novo.limiteDentistas(), "dentista ativo", "dentistas ativos"));
            }
            if (novo.limiteUsuarios() != null) {
                limites.add(quantidade(novo.limiteUsuarios(), "usuário ativo", "usuários ativos"));
            }
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "O plano " + novo.nome() + " permite até "
                    + String.join(" e ", limites) + ". Inative os cadastros excedentes antes de mudar de plano.");
        }
    }

    private static boolean dentro(String caminho, String prefixo) {
        return caminho.equals(prefixo) || caminho.startsWith(prefixo + "/");
    }

    private static String quantidade(int n, String singular, String plural) {
        return n + " " + (n == 1 ? singular : plural);
    }

    private static String sugestao(PlanoEnum plano) {
        PlanoEnum proximo = plano.proximo();
        return proximo == null ? "." : ". Para cadastrar mais, mude para o plano " + proximo.nome() + ".";
    }
}
