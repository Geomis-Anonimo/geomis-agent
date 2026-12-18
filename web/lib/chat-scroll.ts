/** Decisão de "seguir o final" do chat (sem DOM, para poder testar). */

/** Até quantos px do fim ainda conta como "no final". */
export const TOLERANCIA_FIM = 80;

export type Medidas = { scrollHeight: number; scrollTop: number; clientHeight: number };

export function distanciaDoFim(m: Medidas): number {
  return Math.max(0, m.scrollHeight - m.scrollTop - m.clientHeight);
}

export function noFinal(m: Medidas, tolerancia = TOLERANCIA_FIM): boolean {
  return distanciaDoFim(m) <= tolerancia;
}

/**
 * Novo estado de "seguindo o final" depois de um evento de rolagem.
 * - perto do fim: segue (religa);
 * - longe do fim por gesto do usuário: para de seguir;
 * - longe do fim sem gesto (conteúdo crescendo, rolagem do programa): mantém o estado.
 */
export function decidirSeguir(seguindo: boolean, m: Medidas, gestoDoUsuario: boolean, tolerancia = TOLERANCIA_FIM): boolean {
  if (noFinal(m, tolerancia)) return true;
  return gestoDoUsuario ? false : seguindo;
}

/** Mostra o botão "Nova resposta": fora do final e com conteúdo novo desde que saiu. */
export function mostrarBotaoNovo(seguindo: boolean, temNovo: boolean): boolean {
  return !seguindo && temNovo;
}
