import { TestBed } from '@angular/core/testing';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { EntreprisesComponent } from './entreprises';

describe('EntreprisesComponent', () => {
  let http: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({
      imports: [EntreprisesComponent],
      providers: [provideHttpClient(), provideHttpClientTesting()],
    });
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => http.verify());

  it('should load entreprises through the relative /api path and display them', async () => {
    const fixture = TestBed.createComponent(EntreprisesComponent);
    fixture.detectChanges();
    http.expectOne('/api/entreprise/all').flush([{ id: 1, nom: 'Esprit', adresse: 'Ariana' }]);
    await fixture.whenStable();
    expect((fixture.nativeElement as HTMLElement).querySelector('tbody')?.textContent).toContain('Esprit');
  });

  it('should POST a new entreprise then reload the list', () => {
    const fixture = TestBed.createComponent(EntreprisesComponent);
    fixture.detectChanges();
    http.expectOne('/api/entreprise/all').flush([]);

    const component = fixture.componentInstance;
    component.openAdd();
    component.update('nom', 'Vermeg');
    component.update('adresse', 'Tunis');
    component.save();

    const post = http.expectOne('/api/entreprise/add');
    expect(post.request.method).toBe('POST');
    expect(post.request.body).toEqual({ nom: 'Vermeg', adresse: 'Tunis' });
    post.flush({ id: 2, nom: 'Vermeg', adresse: 'Tunis' });
    http.expectOne('/api/entreprise/all').flush([{ id: 2, nom: 'Vermeg', adresse: 'Tunis' }]);
    expect(component.showForm()).toBe(false);
  });
});
