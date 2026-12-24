package tn.esprit.backend;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;
import tn.esprit.backend.entity.Entreprise;
import tn.esprit.backend.entity.Equipe;
import tn.esprit.backend.entity.Projet;
import tn.esprit.backend.entity.ProjetDetaille;
import tn.esprit.backend.repository.EntrepriseRepository;
import tn.esprit.backend.repository.EquipeRepository;
import tn.esprit.backend.repository.ProjetDetailleRepository;
import tn.esprit.backend.repository.ProjetRepository;

import static org.hamcrest.Matchers.hasItem;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Tests d'intégration : requête HTTP -> contrôleur -> service -> repository -> base H2.
 * Transactional annule les écritures après chaque test.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class ApiIntegrationTest {

    @Autowired MockMvc mvc;
    @Autowired EntrepriseRepository entreprises;
    @Autowired EquipeRepository equipes;
    @Autowired ProjetRepository projets;
    @Autowired ProjetDetailleRepository details;

    private Entreprise entreprise() {
        return entreprises.save(Entreprise.builder().nom("Esprit").adresse("Ariana").build());
    }

    private Equipe equipe() {
        Equipe e = new Equipe();
        e.setNom("Ops");
        e.setSpecialite("DevOps");
        return equipes.save(e);
    }

    private Projet projet() {
        return projets.save(Projet.builder().sujet("Pipeline").build());
    }

    @Test
    void entrepriseAjouteePuisListee() throws Exception {
        mvc.perform(post("/entreprise/add").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"nom\":\"Vermeg\",\"adresse\":\"Tunis\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").isNumber());

        for (String url : new String[]{"/entreprise/all", "/entreprises"}) {
            mvc.perform(get(url)).andExpect(status().isOk())
                    .andExpect(jsonPath("$[*].nom", hasItem("Vermeg")));
        }
    }

    @Test
    void entrepriseModifieePuisSupprimee() throws Exception {
        Long id = entreprise().getId();
        mvc.perform(put("/entreprise/update").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":" + id + ",\"nom\":\"Esprit\",\"adresse\":\"Ghazela\"}"))
                .andExpect(jsonPath("$.adresse").value("Ghazela"));
        mvc.perform(get("/entreprise/get/" + id)).andExpect(jsonPath("$.nom").value("Esprit"));
        mvc.perform(delete("/entreprise/delete/" + id)).andExpect(status().isOk());
        assertFalse(entreprises.existsById(id));
    }

    @Test
    void equipeCrudEtAffectations() throws Exception {
        Long entrepriseId = entreprise().getId();
        Long equipeId = equipe().getId();
        Long projetId = projet().getId();

        mvc.perform(put("/equipe/assign-entreprise/" + equipeId + "/" + entrepriseId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.entreprise.nom").value("Esprit"));
        mvc.perform(put("/equipe/assign-projet/" + equipeId + "/" + projetId))
                .andExpect(status().isOk());
        mvc.perform(get("/equipe/by-entreprise/" + entrepriseId))
                .andExpect(jsonPath("$.length()").value(1));
        mvc.perform(get("/equipe/get/" + equipeId)).andExpect(jsonPath("$.nom").value("Ops"));
        mvc.perform(get("/equipe/all")).andExpect(jsonPath("$[*].nom", hasItem("Ops")));

        mvc.perform(post("/equipe/add").contentType(MediaType.APPLICATION_JSON)
                .content("{\"nom\":\"Dev\",\"specialite\":\"Java\"}")).andExpect(status().isOk());
        Long autre = equipe().getId();
        mvc.perform(put("/equipe/update").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":" + autre + ",\"nom\":\"QA\",\"specialite\":\"Tests\"}"))
                .andExpect(jsonPath("$.nom").value("QA"));
        mvc.perform(delete("/equipe/delete/" + autre)).andExpect(status().isOk());
        assertFalse(equipes.existsById(autre));
    }

    @Test
    void projetCrud() throws Exception {
        mvc.perform(post("/projet/add").contentType(MediaType.APPLICATION_JSON)
                .content("{\"sujet\":\"Kubernetes\"}")).andExpect(jsonPath("$.id").isNumber());
        mvc.perform(get("/projet/all")).andExpect(jsonPath("$[*].sujet", hasItem("Kubernetes")));

        Long id = projet().getId();
        mvc.perform(put("/projet/update").contentType(MediaType.APPLICATION_JSON)
                .content("{\"id\":" + id + ",\"sujet\":\"Docker\"}")).andExpect(status().isOk());
        mvc.perform(get("/projet/get/" + id)).andExpect(jsonPath("$.sujet").value("Docker"));
        mvc.perform(delete("/projet/delete/" + id)).andExpect(status().isOk());
        assertFalse(projets.existsById(id));
    }

    @Test
    void projetDetailleCrudEtAffectation() throws Exception {
        mvc.perform(post("/projet-detaille/add").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"description\":\"API\",\"technologie\":\"Spring\","
                                + "\"coutProvisoire\":1500.5,\"dateDebut\":\"2026-12-01\"}"))
                .andExpect(jsonPath("$.dateDebut").value("2026-12-01"));
        mvc.perform(get("/projet-detaille/all"))
                .andExpect(jsonPath("$[*].technologie", hasItem("Spring")));

        ProjetDetaille d = new ProjetDetaille();
        d.setDescription("IHM");
        Long id = details.save(d).getId();
        Long projetId = projet().getId();
        mvc.perform(put("/projet-detaille/assign-projet/" + id + "/" + projetId))
                .andExpect(status().isOk());
        mvc.perform(get("/projet-detaille/by-projet/" + projetId))
                .andExpect(jsonPath("$.length()").value(1));
        mvc.perform(put("/projet-detaille/update").contentType(MediaType.APPLICATION_JSON)
                .content("{\"id\":" + id + ",\"description\":\"Angular\"}")).andExpect(status().isOk());
        mvc.perform(get("/projet-detaille/get/" + id))
                .andExpect(jsonPath("$.description").value("Angular"));
        mvc.perform(delete("/projet-detaille/delete/" + id)).andExpect(status().isOk());
        assertFalse(details.existsById(id));
    }

    @Test
    void affectationInconnueRetourne404() throws Exception {
        mvc.perform(put("/equipe/assign-entreprise/9999/9999")).andExpect(status().isNotFound());
        mvc.perform(put("/equipe/assign-projet/" + equipe().getId() + "/9999"))
                .andExpect(status().isNotFound());
        mvc.perform(put("/projet-detaille/assign-projet/9999/9999")).andExpect(status().isNotFound());
    }

    @Test
    void sondesKubernetesDisponibles() throws Exception {
        mvc.perform(get("/actuator/health/liveness")).andExpect(jsonPath("$.status").value("UP"));
        mvc.perform(get("/actuator/health/readiness")).andExpect(jsonPath("$.status").value("UP"));
    }
}
