import { Routes } from '@angular/router';
import { signedInGuard } from './auth/signed-in.guard';

export const routes: Routes = [
  {
    path: '',
    pathMatch: 'full',
    title: 'Loop Arena',
    loadComponent: () => import('./home/home').then((m) => m.Home),
  },
  {
    path: 'perfil',
    title: 'Seu perfil · Loop Arena',
    canActivate: [signedInGuard],
    loadComponent: () => import('./profile/profile-page').then((m) => m.ProfilePage),
  },
  {
    path: 'salas',
    title: 'Salas · Loop Arena',
    canActivate: [signedInGuard],
    loadComponent: () => import('./lobby/lobby-page').then((m) => m.LobbyPage),
  },
  {
    path: 'salas/:roomId',
    title: 'Sala · Loop Arena',
    canActivate: [signedInGuard],
    loadComponent: () => import('./lobby/room-page').then((m) => m.RoomPage),
  },
  {
    path: 'partidas/:matchId',
    title: 'Partida · Loop Arena',
    canActivate: [signedInGuard],
    loadComponent: () => import('./game/match-page').then((m) => m.MatchPage),
  },
  {
    path: '**',
    title: 'Página não encontrada · Loop Arena',
    loadComponent: () => import('./not-found/not-found').then((m) => m.NotFound),
  },
];
