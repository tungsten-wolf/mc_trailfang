"""Verify the permission and regrouping fixtures independently of the fight scores."""
import argparse, csv
from pathlib import Path

HERE=Path(__file__).resolve().parent
TESTS="""live oneResponse nearest handover nextIncident escortRecall guardRecall reassigned restricted youngEscort
noAI riding noHit cancel zero trustGuard trustEscort standingDown truceEscort truceGuard recallEscort
sittingGuard sittingEscort lostGrudge newOwner released wall distance tooFar cooldown invulnerable noPvp
expire creative spectator allied hidden ownerTeamByName teammatesBefore leashedGuard
leashedEscort young hurt guardDisabled escortDisabled""".split()
ONLINE="alliedOwners hiddenBack hiddenOwner".split()
RETURN="""firstSighting noPvp allied trusted truce recall samePrice unready smaller stale woundedEnemy""".split()

def audit(folder):
    with (folder/'checks.csv').open(newline='',encoding='ascii') as src:
        rows=list(csv.DictReader(src))
    ids={(k,str(i)) for k in TESTS for i in (0,1)}|{(k,"0") for k in ONLINE}
    assert len(rows)==len(ids)==93 and {(r["case"],r["offline"]) for r in rows}==ids
    replies=0
    for r in rows:
        k=r['case']
        expected=2 if k=='nextIncident' else int(k in {'live','oneResponse','nearest','handover'})
        opener=k not in {'noHit','cancel','zero','teammatesBefore'}
        assert int(r['opener'])==opener and int(r['recorded'])==(opener and k!='tooFar'),r
        assert expected==int(r['expected'])==int(r['actual']) and not int(r['innocent']),r
        replies+=expected
    with (folder/'shelter.csv').open(newline='',encoding='ascii') as src:
        bands=list(csv.DictReader(src))
    assert len(bands)==len(RETURN) and set(RETURN)=={r["case"] for r in bands}
    for r in bands:
        count={'smaller':3,'woundedEnemy':4}.get(r['case'],0)
        assert int(r['returned'])==count and int(r['remaining'])==int(r['remainingGoal'])==6-count,r
        assert r['injured']==r['pup']=='1',r
    assert (folder/'jar.sha256').read_text(encoding='ascii').strip()=='00bf182969ff5ec6831dca30bf3a2e630c27e24081989cb377036ff849386664'
    print(len(rows),'counters checked,',replies,'valid bites,',len(bands),'shelter cases verified')

if __name__=='__main__':
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('folder',nargs='?',type=Path,default=HERE/'safety')
    audit(parser.parse_args().folder)
