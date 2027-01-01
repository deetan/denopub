import type { AudioTrack, Item, Named, Video } from '../api/models';
import type { ResumeTarget } from '../data/repo';
import { channelsLabel } from '../player/controller';
import { S } from './strings';

/** The film part / episode Play would start: its voiceovers are the ones worth showing. */
export function videoToPlay(it: Item, resume: ResumeTarget | null): Video | null {
  const seasons = it.seasons || [];
  const s = seasons.filter((x) => !!resume && x.number === resume.season)[0] || seasons[0];
  const vs = s ? s.episodes : it.videos || [];
  return vs.filter((v) => !!resume && v.number === resume.episode)[0] || vs[0] || null;
}

const clean = (n?: Named | null) => ((n && n.title) || '').trim();

/**
 * Voiceovers in kino.pub's order, named like the player's chips (studio, else type, else language):
 * "LostFilm (multi-voice, 5.1)", "Original (ENG)". Russian and stereo are not spelled out; the same
 * voiceover in several codecs is one entry. Same rules as denopub's AudioSummary.kt.
 */
export function audioLabels(audios: AudioTrack[] | null | undefined): string[] {
  const groups: { key: string; author: string; type: string; lang: string; ch: number }[] = [];
  (audios || []).slice().sort((a, b) => a.index - b.index).forEach((a) => {
    const author = clean(a.author);
    const type = S.voiceType(clean(a.type));
    const lang = (a.lang || '').trim().toUpperCase();
    const key = [author, type, lang].join('|');
    const same = groups.filter((g) => g.key === key)[0];
    if (same) same.ch = Math.max(same.ch, a.channels || 0);
    else groups.push({ key, author, type, lang, ch: a.channels || 0 });
  });
  return groups.map((g) => {
    const name = g.author || g.type || g.lang || S.originalAudio;
    const details = [
      g.author ? g.type.toLowerCase() : '',
      g.lang !== 'RUS' && g.lang !== name ? g.lang : '',
      g.ch > 2 ? channelsLabel(g.ch) : '',
    ].filter(Boolean);
    return details.length ? name + ' (' + details.join(', ') + ')' : name;
  });
}
