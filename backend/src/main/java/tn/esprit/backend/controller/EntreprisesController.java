package tn.esprit.backend.controller;

import lombok.AllArgsConstructor;
import org.springframework.web.bind.annotation.CrossOrigin;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import tn.esprit.backend.entity.Entreprise;
import tn.esprit.backend.service.IEntrepriseService;

import java.util.List;

/** Expose GET /entreprises, équivalent REST de GET /entreprise/all. */
@RestController
@AllArgsConstructor
@CrossOrigin("*")
public class EntreprisesController {

    IEntrepriseService entrepriseService;

    @GetMapping("/entreprises")
    public List<Entreprise> getEntreprises() {
        return entrepriseService.getAllEntreprises();
    }
}
