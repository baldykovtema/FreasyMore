// Связь телевизора и телефонов через Supabase Realtime (broadcast), без базы данных.
// Общий канал комнаты: вход игроков, действия, состояние игры.
// Слово показывающему уходит по его личному каналу, чтобы другие телефоны его не получали.
const SB_URL = 'https://ywqxrbmgmvpbeytxjkpi.supabase.co';
const SB_KEY = 'sb_publishable_igyJK68YpyJYo-0KNrVZPA_rm6_gIRg';
let _sb = null;
function crocChannel(name, onMsg, onStatus) {
  if (!_sb) _sb = supabase.createClient(SB_URL, SB_KEY, {
    auth: { persistSession: false, autoRefreshToken: false },
    realtime: { params: { eventsPerSecond: 20 } }
  });
  const ch = _sb.channel('croc-' + name, { config: { broadcast: { self: false, ack: false } } });
  if (onMsg) ch.on('broadcast', { event: 'm' }, ({ payload }) => onMsg(payload));
  ch.subscribe(s => onStatus && onStatus(s));
  return {
    send(msg) { ch.send({ type: 'broadcast', event: 'm', payload: msg }); },
    close() { _sb.removeChannel(ch); }
  };
}
