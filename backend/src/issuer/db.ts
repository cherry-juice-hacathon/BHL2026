import {DatabaseSync} from 'node:sqlite';
import {Config} from './config';
import {check,encode} from '../protocol/cbor';
import {sha} from '../protocol/crypto';
export class LedgerDb{
 readonly sql:DatabaseSync;
 constructor(cfg:Config){this.sql=new DatabaseSync(cfg.database);this.sql.exec('PRAGMA journal_mode=WAL; PRAGMA synchronous=FULL; PRAGMA foreign_keys=ON; PRAGMA busy_timeout=5000;');
 // Do not silently migrate grouped device permissions or reinterpret existing ledger policy.
 check(!this.get("SELECT name FROM sqlite_schema WHERE type='table' AND name IN ('managed_models','enabled_models','disabled_models','revoked_models') LIMIT 1"),'Old grouped device-policy database: provision a new test database or explicitly migrate verified variants before startup');
 this.sql.exec(`
 CREATE TABLE IF NOT EXISTS meta(k TEXT PRIMARY KEY,v TEXT NOT NULL);
 CREATE TABLE IF NOT EXISTS wallets(id TEXT PRIMARY KEY,spki BLOB NOT NULL UNIQUE,cert BLOB NOT NULL,name TEXT NOT NULL,revoked INTEGER NOT NULL DEFAULT 0);
 CREATE TABLE IF NOT EXISTS registration(challenge TEXT PRIMARY KEY,spki BLOB NOT NULL,name TEXT NOT NULL,expires INTEGER NOT NULL,used INTEGER NOT NULL DEFAULT 0);
 CREATE TABLE IF NOT EXISTS mint_requests(wallet TEXT NOT NULL,request TEXT NOT NULL,amount TEXT NOT NULL,challenge BLOB NOT NULL,expires INTEGER NOT NULL,body BLOB,result BLOB,PRIMARY KEY(wallet,request));
 CREATE TABLE IF NOT EXISTS payu_topups(id TEXT PRIMARY KEY,wallet TEXT NOT NULL REFERENCES wallets(id),amount TEXT NOT NULL,pos_id TEXT NOT NULL,state TEXT NOT NULL CHECK(state IN ('CREATING','PENDING','WAITING_FOR_CONFIRMATION','COMPLETED','CANCELED','CONSUMED')),provider_order TEXT UNIQUE,redirect TEXT NOT NULL DEFAULT '',created INTEGER NOT NULL,updated INTEGER NOT NULL,last_create INTEGER NOT NULL DEFAULT 0,consumed_request TEXT, CHECK((state='CONSUMED')=(consumed_request IS NOT NULL)));
 CREATE INDEX IF NOT EXISTS payu_wallet ON payu_topups(wallet,state);
 CREATE TABLE IF NOT EXISTS payu_mint_claims(wallet TEXT NOT NULL,request TEXT NOT NULL,topup TEXT NOT NULL REFERENCES payu_topups(id),PRIMARY KEY(wallet,request),FOREIGN KEY(wallet,request) REFERENCES mint_requests(wallet,request));
 CREATE TABLE IF NOT EXISTS nodes(id TEXT PRIMARY KEY,kind TEXT NOT NULL,body BLOB NOT NULL);
 CREATE TABLE IF NOT EXISTS coins(id TEXT PRIMARY KEY,origin TEXT NOT NULL,wallet TEXT NOT NULL,key_id TEXT NOT NULL,amount TEXT NOT NULL,output BLOB NOT NULL,hardware TEXT NOT NULL);
 CREATE INDEX IF NOT EXISTS coins_wallet ON coins(wallet);
 CREATE INDEX IF NOT EXISTS coins_variant ON coins(json_extract(hardware,'$.brand'),json_extract(hardware,'$.model'),json_extract(hardware,'$.profile'),json_extract(hardware,'$.usageLimit'));
 CREATE TABLE IF NOT EXISTS issuer_keys(key_id TEXT PRIMARY KEY,mint TEXT NOT NULL);
 CREATE TABLE IF NOT EXISTS spends(coin TEXT PRIMARY KEY,spend TEXT NOT NULL,kind TEXT NOT NULL,evidence BLOB NOT NULL);
 CREATE TABLE IF NOT EXISTS conflict_spends(coin TEXT NOT NULL,spend TEXT NOT NULL,kind TEXT NOT NULL,evidence BLOB NOT NULL,PRIMARY KEY(coin,spend));
 CREATE TABLE IF NOT EXISTS links(parent TEXT NOT NULL,child TEXT NOT NULL,PRIMARY KEY(parent,child));
 CREATE TABLE IF NOT EXISTS quarantine(coin TEXT PRIMARY KEY,reason TEXT NOT NULL);
 CREATE TABLE IF NOT EXISTS online_results(id TEXT PRIMARY KEY,kind TEXT NOT NULL,coin TEXT NOT NULL,wallet TEXT NOT NULL,entry BLOB NOT NULL);
 CREATE TABLE IF NOT EXISTS policies(id TEXT PRIMARY KEY,body BLOB NOT NULL);
 CREATE TABLE IF NOT EXISTS trust(version INTEGER PRIMARY KEY,package BLOB NOT NULL);
 CREATE TABLE IF NOT EXISTS model_variants(brand TEXT NOT NULL,model TEXT NOT NULL,profile INTEGER NOT NULL CHECK(profile IN (1,2)),usage TEXT NOT NULL CHECK(usage IN ('hardware','software')),qualified INTEGER NOT NULL,new_keys INTEGER NOT NULL,archived INTEGER NOT NULL DEFAULT 0,revoked INTEGER NOT NULL DEFAULT 0,PRIMARY KEY(brand,model,profile,usage));
 CREATE TABLE IF NOT EXISTS registration_attempts(id INTEGER PRIMARY KEY AUTOINCREMENT,created INTEGER NOT NULL,stage TEXT NOT NULL,result TEXT NOT NULL,reason TEXT NOT NULL,wallet TEXT,challenge TEXT,brand TEXT,model TEXT,profile INTEGER,usage TEXT,source TEXT NOT NULL);
 CREATE TABLE IF NOT EXISTS registration_diagnostics(challenge TEXT NOT NULL,profile INTEGER NOT NULL,PRIMARY KEY(challenge,profile));
 CREATE TABLE IF NOT EXISTS variant_registrations(wallet TEXT NOT NULL REFERENCES wallets(id),brand TEXT NOT NULL,model TEXT NOT NULL,profile INTEGER NOT NULL CHECK(profile IN (1,2)),usage TEXT NOT NULL CHECK(usage IN ('hardware','software')),PRIMARY KEY(brand,model,profile,usage,wallet));
 CREATE TABLE IF NOT EXISTS admin_notes(kind TEXT NOT NULL,ref TEXT NOT NULL,note TEXT NOT NULL,PRIMARY KEY(kind,ref));
 CREATE TABLE IF NOT EXISTS wallet_limits(wallet TEXT PRIMARY KEY,budget TEXT NOT NULL);
 CREATE TABLE IF NOT EXISTS admin_settings(k TEXT PRIMARY KEY,v TEXT NOT NULL);
 CREATE TABLE IF NOT EXISTS revoked_serials(serial TEXT PRIMARY KEY);
 CREATE TABLE IF NOT EXISTS outbox(id INTEGER PRIMARY KEY AUTOINCREMENT,kind TEXT NOT NULL,body TEXT NOT NULL,created INTEGER NOT NULL);
 CREATE TABLE IF NOT EXISTS chunks(hash TEXT NOT NULL,part INTEGER NOT NULL,count INTEGER NOT NULL,body BLOB NOT NULL,created INTEGER NOT NULL,PRIMARY KEY(hash,part));
 CREATE TABLE IF NOT EXISTS reports(hash TEXT PRIMARY KEY,wallet TEXT NOT NULL,body BLOB NOT NULL,result BLOB NOT NULL);
 CREATE TABLE IF NOT EXISTS issuance(wallet TEXT PRIMARY KEY,total TEXT NOT NULL);
 `);
 // Reject silent changes to the historical verification inputs. Revocations are DB rows.
 const qualification=sha(Buffer.from(JSON.stringify({
 roots:cfg.attestation.roots.map(r=>sha(r).toString('hex')).sort(),
 models:cfg.attestation.models.map(m=>JSON.stringify([m.brand,m.model,m.profile,m.usageLimit,m.newKeys,m.qualified])).sort(),
 minPatch:cfg.attestation.minPatch,experimental:cfg.attestation.allowExperimental,
 skew:cfg.attestation.skewSeconds,policy:encode(cfg.policy).toString('hex')
 }))).toString('hex');
 this.tx(()=>{for(const [k,v] of [['network',cfg.network.toString('hex')],['issuer',cfg.spki.toString('hex')],['mode',cfg.attestation.mock?'MOCK':'TEST'],['qualification',qualification]]){const old=this.get('SELECT v FROM meta WHERE k=?',k);check(!old||old.v===v,'Database belongs to another issuer/network');this.run('INSERT OR IGNORE INTO meta(k,v) VALUES(?,?)',k,v);}});}
 tx<T>(fn:()=>T):T{this.sql.exec('BEGIN IMMEDIATE');try{const x=fn();this.sql.exec('COMMIT');return x;}catch(e){this.sql.exec('ROLLBACK');throw e;}}
 get(q:string,...v:(string|number|Buffer|null)[]):any{return this.sql.prepare(q).get(...v);}
 all(q:string,...v:(string|number|Buffer|null)[]):any[]{return this.sql.prepare(q).all(...v);}
 run(q:string,...v:(string|number|Buffer|null)[]){return this.sql.prepare(q).run(...v);}
}
