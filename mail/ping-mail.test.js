// Run with: node mail/ping-mail.test.js
const assert = require('assert');
const fs = require('fs');
const vm = require('vm');

const ctx = vm.createContext({});
vm.runInContext(fs.readFileSync(__dirname + '/ping-mail.gs', 'utf8')
  .replace("['Your name']", "['Dom', 'Dominic']").replace('VIP = []', "VIP = ['Boss@corp.com']"), ctx);

const msg = (o) => ({
  getFrom: () => o.from || 'Kim Lee <kim@corp.com>', getTo: () => o.to || 'me@corp.com',
  getHeader: h => (o.headers || {})[h] || '', getPlainBody: () => o.body || 'Numbers attached.',
  getSubject: () => o.subject || 'Report', getDate: () => new Date(o.at || 2), isDraft: () => false,
});
const level = (o, earlier = []) => {
  const m = msg(o);
  return ctx.decide(ctx.describe(m, [...earlier.map(msg), m], ['me@corp.com']));
};
const many = 'a@corp.com, "Lee, Bo" <b@corp.com>, c@corp.com, Me <ME@corp.com>';
const others = 'a@corp.com, b@corp.com';

const cases = [
  ['only to me', {}, '!'],
  ['name, only in Cc', { to: others, body: 'Dom can check this' }, '!'],
  ['Korean name ending', { to: others, body: 'Dom님 확인 부탁드려요' }, '!'],
  ['hey team with a question', { to: many, body: 'Hey team,\ncan someone send the numbers?' }, '!'],
  ['hi marketing team, no request', { to: many, body: 'Hi Marketing team,\nwe hit the target.' }, '?'],
  ['many people, a question', { to: many, body: 'Is the banner live?' }, '?'],
  ['many people, no request', { to: many }, ''],
  ['hey team, only in Cc', { to: others, body: 'Hey team, any news?' }, '?'],
  ['only in Cc', { to: others, body: 'Any news?' }, ''],
  ['newsletter with my name', { body: 'Hi Dom, buy now', headers: { 'List-Unsubscribe': '<x>' } }, ''],
  ['Google Group is no newsletter', { to: 'team@corp.com', body: 'Hi all, any news?', headers: { 'List-Unsubscribe': '<x>', 'X-Google-Group-Id': '1' } }, '?'],
  ['automatic', { from: 'Jira <noreply@corp.com>' }, ''],
  ['VIP, only in Cc', { from: 'Boss <boss@corp.com>', to: others }, '!'],
  ['my own mail', { from: 'me@corp.com' }, ''],
  ['name only in the quote', { to: others, body: 'Thanks\n\nOn Mon, 5 Jan 2026 at 10:00, Dom <me@corp.com>\nwrote:\n> Dom?' }, ''],
  ['name only in an Outlook quote', { to: others, body: 'Thanks\n\nFrom: Dom Smith\nSent: Monday' }, ''],
  ['name inside a word or address', { to: others, body: 'freedom domain dom@corp.com https://x.com/dom?a' }, ''],
];
for (const [name, mail, expected] of cases) assert.strictEqual(level(mail), expected, name);
assert.strictEqual(level({ to: others }, [{ from: 'Dom <me@corp.com>', at: 1 }]), '!', 'chain I wrote in');
assert.strictEqual(level({ to: others }, [{ from: 'x@corp.com', at: 1 }]), '', 'chain I only read');
assert.strictEqual(ctx.senderName('"Lee: Kim" <kim@corp.com>'), 'Lee Kim');
console.log(cases.length + 3 + ' mail rules ok');
