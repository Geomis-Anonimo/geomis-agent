import test from "node:test";
import assert from "node:assert/strict";
import { decidirSeguir, distanciaDoFim, mostrarBotaoNovo, noFinal } from "../../web/lib/chat-scroll.js";

const m = (scrollTop: number, scrollHeight = 2000, clientHeight = 500) => ({ scrollTop, scrollHeight, clientHeight });

test("distância e tolerância de 80 px", () => {
  assert.equal(distanciaDoFim(m(1500)), 0);
  assert.equal(noFinal(m(1420)), true); // 80 px
  assert.equal(noFinal(m(1419)), false); // 81 px
  assert.equal(distanciaDoFim(m(1600)), 0); // nunca negativa
});

test("gesto para cima longe do fim desliga o acompanhamento", () => {
  assert.equal(decidirSeguir(true, m(800), true), false);
});

test("conteúdo crescendo (sem gesto) não desliga", () => {
  assert.equal(decidirSeguir(true, m(1000), false), true);
});

test("parado acima sem gesto continua parado", () => {
  assert.equal(decidirSeguir(false, m(800), false), false);
});

test("voltar ao final religa, com ou sem gesto", () => {
  assert.equal(decidirSeguir(false, m(1450), true), true);
  assert.equal(decidirSeguir(false, m(1500), false), true);
});

test("pequeno desvio dentro da tolerância não desliga", () => {
  assert.equal(decidirSeguir(true, m(1440), true), true);
});

test("botão só aparece fora do final e com conteúdo novo", () => {
  assert.equal(mostrarBotaoNovo(true, true), false);
  assert.equal(mostrarBotaoNovo(false, false), false);
  assert.equal(mostrarBotaoNovo(false, true), true);
});
