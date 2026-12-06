import { Component, inject, signal } from '@angular/core';
import { Router, RouterLink, RouterLinkActive, RouterOutlet } from '@angular/router';
import { NotificationBellComponent } from './components/notification-bell';
import { AuthService } from './services/auth.service';

@Component({
  imports: [RouterOutlet, RouterLink, RouterLinkActive, NotificationBellComponent],
  selector: 'app-root',
  styleUrl: './app.scss',
  templateUrl: './app.html',
})
export class App {
  private readonly router = inject(Router);
  private readonly auth = inject(AuthService);

  protected readonly connected = this.auth.connected;
  protected readonly profile = this.auth.profile;
  protected readonly openMenu = signal<string | null>(null);

  protected toggleMenu(menu: string) {
    this.openMenu.update(current => current === menu ? null : menu);
  }

  protected closeMenu() {
    this.openMenu.set(null);
  }

  constructor() {
    if (sessionStorage.getItem('access_token')) {
      this.auth.loadProfile().subscribe({
        error: () => this.auth.clearSession(),
      });
    }
  }

  protected logout() {
    this.closeMenu();
    this.auth.clearSession();
    void this.router.navigateByUrl('/');
  }
}
