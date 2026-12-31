/**
 * Runs inside your work Gmail (script.google.com) and decides which mails deserve a ping.
 * For those it sends you a short "[Ping!] 14:32 Kim: Subject" mail, which LINE WORKS Ping turns
 * into the loud alert. "[Ping?]" is the quiet version. Nothing leaves your mailbox.
 */

// Your names, as people write them in a mail.
const NAMES = ['Your name'];
// These people always ping. Addresses, for example 'boss@company.com'.
const VIP = [];

/** Run this once. It starts the check every minute and sends a test ping. */
function setup() {
  ScriptApp.getProjectTriggers().forEach(t => ScriptApp.deleteTrigger(t));
  ScriptApp.newTrigger('checkMail').timeBased().everyMinutes(1).create();
  sendPing('!', 'Mail Ping', 'Test, it works');
}

function checkMail() {
  const lock = LockService.getScriptLock();
  if (!lock.tryLock(0)) return; // The previous check is still running.
  const props = PropertiesService.getScriptProperties();
  const load = (key, fallback) => JSON.parse(props.getProperty(key) || fallback);
  const now = Date.now();
  // Looks back 10 minutes, so a failed check or a slow delivery loses nothing.
  const since = load('last', String(now)) - 10 * 60000;
  const seen = load('seen', '[]');
  const pings = load('pings', '{}');
  let failure;
  const me = [Session.getEffectiveUser().getEmail(), ...GmailApp.getAliases()].map(a => a.toLowerCase());

  try {
    for (const thread of GmailApp.search('in:inbox is:unread after:' + Math.floor(since / 1000), 0, 50)) {
      const messages = thread.getMessages();
      for (const m of messages) {
        if (!m.isUnread() || m.isDraft() || m.getDate() < since || seen.includes(m.getId())) continue;
        try {
          if (!/^\[Ping[!?]\]/.test(m.getSubject())) {
            const level = decide(describe(m, messages, me));
            if (level) pings[sendPing(level, senderName(m.getFrom()), m.getSubject())] = thread.getId();
          }
          seen.push(m.getId());
        } catch (e) {
          failure = e; // Tried again in a minute; the other mails go on.
        }
      }
    }
    removeReadPings(pings);
    if (failure) throw failure;
    props.setProperty('last', String(now));
  } finally {
    // A property holds 9 KB.
    props.setProperty('seen', JSON.stringify(seen.slice(-400)));
    props.setProperty('pings', JSON.stringify(Object.fromEntries(Object.entries(pings).slice(-30))));
    lock.releaseLock();
  }
}

/** The ping disappears from the phone once you've read or archived the real mail anywhere. */
function removeReadPings(pings) {
  if (!Object.keys(pings).length) return;
  const unread = GmailApp.search('in:inbox is:unread newer_than:3d', 0, 200).map(t => t.getId());
  for (const thread of GmailApp.search('in:inbox subject:Ping newer_than:3d', 0, 50)) {
    const subject = thread.getFirstMessageSubject();
    // Only mails this script has sent itself are in the list.
    if (!pings[subject] || unread.includes(pings[subject])) continue;
    thread.moveToTrash();
    delete pings[subject];
  }
}

function sendPing(level, sender, subject) {
  const me = Session.getEffectiveUser().getEmail();
  const time = Utilities.formatDate(new Date(), Session.getScriptTimeZone(), 'HH:mm');
  const line = `[Ping${level}] ${time} ${sender}: ${subject}`.replace(/\s+/g, ' ').trim().slice(0, 200);
  // Gmail may stay silent for mails from yourself, so it comes from the no-reply address.
  GmailApp.sendEmail(me, line, 'Open the original mail to reply. This one deletes itself after that.',
    { name: 'Ping', noReply: true });
  return line;
}

function senderName(from) {
  return (from.replace(/<[^>]*>/, '').replace(/["':]/g, '').trim() || from.replace(/[<>:]/g, '')).slice(0, 40);
}

function describe(m, thread, me) {
  const addresses = list => (list.toLowerCase().match(/[^\s<>",;]+@[^\s<>",;]+/g) || []);
  const from = addresses(m.getFrom())[0] || '';
  const to = addresses(m.getTo());
  const mine = list => list.some(a => me.includes(a));
  const auto = m.getHeader('Auto-Submitted');
  return {
    from,
    fromMe: me.includes(from),
    toMe: mine(to),
    toCount: to.length,
    // Google Groups adds newsletter headers to normal team mails too.
    automatic: /no-?reply|do-?not-?reply|notifications?@/.test(from) || Boolean(auto && auto !== 'no') ||
      Boolean(m.getHeader('List-Unsubscribe') && !m.getHeader('X-Google-Group-Id')),
    iWroteBefore: thread.some(o => !o.isDraft() && o.getDate() < m.getDate() && mine(addresses(o.getFrom()))),
    text: newText(m.getPlainBody()),
    subject: m.getSubject(),
  };
}

/** The mail without quoted history, links and addresses, which would match names and "?". */
function newText(body) {
  const quote = [
    /^>/m, /^On [\s\S]{0,200}?wrote:\s*$/m, /^Am [\s\S]{0,200}?schrieb[\s\S]{0,120}?:\s*$/m,
    /^.{0,150}작성:\s*$/m, /^\W*(From|Von|보낸 ?사람|差出人)\W*: ?.*/m, /^-+ ?(Original|Forwarded|Ursprüngliche)/im, /^_{10,}/m,
  ].map(r => body.search(r)).filter(i => i >= 0);
  return body.slice(0, Math.min(body.length, ...quote)).replace(/https?:\/\/\S+|\S+@\S+\.\S+/g, ' ');
}

/** '!' rings, '?' is a quiet notification, '' is nothing. The first rule that fits wins. */
function decide(mail) {
  if (mail.fromMe) return '';
  if (VIP.some(v => v.toLowerCase() === mail.from)) return '!';
  if (mail.automatic) return '';
  // Same rule as in the app: "Dom" is in "Dom님", but not in "freedom" or "Dominic".
  const named = NAMES.some(n => new RegExp('(?<![\\p{L}\\p{N}])' + n.replace(/[.*+?^${}()|[\]\\]/g, '\\$&') +
    '(?![A-Za-z\\u00C0-\\u024F\\p{N}])', 'iu').test(mail.subject + '\n' + mail.text));
  if (named || mail.iWroteBefore) return '!';
  if (mail.toMe && mail.toCount <= 3) return '!';

  const team = /\b(hi|hey|hello|dear|morning|afternoon|hallo|liebes?|moin|morgen)[ ,]+(\S+ ){0,2}(team|all|every(one|body)|guys|folks|both|zusammen|leute|kolleg\S*)\b|여러분|팀원|모두|다들/i
    .test(mail.text.slice(0, 200));
  const request = /\?|？|\b(please|pls|could you|can you|kindly|need you|let (me|us) know|asap|deadline|bitte)\b|부탁|확인|검토|회신|요청|お願い|ご確認/i
    .test(mail.text);
  if (mail.toMe && team && request) return '!';
  return team || (mail.toMe && request) ? '?' : '';
}
