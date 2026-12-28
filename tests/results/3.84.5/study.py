"""Use the 3.84.4 protocol unchanged. Compare the 3.84.5 stride with its predecessor."""
import argparse
from pathlib import Path
import sys

HERE=Path(__file__).resolve().parent
shared=HERE.parent/"3.84.4"
sys.path.insert(0,str(shared))
import trials
import collect
import verify
import tracks
import report
import controls
import timeline
import evidence
import pilots
import contacts
import first_turn
import repeat
import guide
import approaches


def configure():
    trials.VERSIONS.update(base="3.84.4",full="3.84.5",off="3.84.5")
    trials.OPENING_MODES.add("base")
    # Additional placements reserved for the final build. Keep the original
    # real-time trials and all of their controls under their original names.
    trials.SUPPLEMENT = tuple(
        trials.Series(grade+"-fresh",24,2,317500,20,521,28947,318,587,8927,("base","off","full"),
                      armor=True,grade=grade)
        for grade in ("flat","up","down")
    )


def check_controls():
    rows=collect.read(HERE/"controls.csv")
    checks={r["name"]:r for r in rows}
    assert len(rows)==len(checks) and checks.keys()==controls.CHECKS.keys()
    for name,r in checks.items():
        assert r["sha256"]==trials.digest(trials.release("full"))
        assert r["args"]==" ".join(controls.CHECKS[name]) and int(r["n"])>0
        if name not in controls.GUARD:
            assert r["unsafe"]=="0"
        if name=="body":
            assert int(r["bites"])>0 and r["far"]=="0"
        elif name=="neutral":
            assert int(r["n"])==192 and int(r["reactions"])==48
            assert r["falseReactions"]=="0" and 0<=int(r["aligned"])<=48
        elif name not in controls.GUARD:
            assert r["reactions"]=="0"
    print("Regression tests",len(rows),"sessions,",sum(int(r["n"]) for r in rows),"cases")
    observed=collect.read(HERE/"practice.csv")
    assert len(observed)==3 and len({r["layout"] for r in observed})==3
    for event in observed:
        lower,entry,raise_at,bite,end=(int(event[k]) for k in ("lowered","entered","rearmed","bite","through"))
        assert end==min(int(event["ticks"]),lower+11)
        assert entry<0 or lower<=entry<=end and (raise_at<0 or entry<raise_at)
        assert (event["before"]=="true")== (lower<=bite<=end and (raise_at<0 or bite<raise_at))


def main():
    if not __debug__:
        raise RuntimeError("Run without -O")
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument("action",choices=("run","collect","archive","verify","report","controls","recheck"))
    p.add_argument("--paper",type=Path)
    p.add_argument("--scratch",type=Path)
    p.add_argument("--data",type=Path,default=HERE/"data")
    p.add_argument("--output",type=Path)
    p.add_argument("--only",nargs="+")
    p.add_argument("--fresh",action="store_true",help="render only the reserved 20 TPS armored trials")
    p.add_argument("--guide",type=Path,help="also write the published study's six-scene index next to its report")
    opts=p.parse_args()
    if opts.guide and (opts.action!="report" or opts.fresh or opts.data.resolve()!=HERE/"data"):
        p.error("the guided examples apply to the original full report only")
    if opts.fresh and opts.action!="report":
        p.error("--fresh only applies to report")
    if opts.action in ("run","controls") and not opts.paper:
        p.error("provide --paper")
    if opts.action in ("run","collect","archive","controls") and not opts.scratch:
        p.error("provide --scratch")
    if opts.action=="report" and not opts.output:
        p.error("provide --output")
    if opts.action=="recheck" and not (opts.scratch and opts.output):
        p.error("provide --scratch and --output for the independent runs")
    configure()
    if opts.only:
        valid = controls.CHECKS if opts.action=="controls" else [j[0] for j in trials.jobs()]
        if opts.action not in ("run","collect","controls") or any(name not in valid for name in opts.only):
            p.error("choose a job from " + ", ".join(valid))
    if opts.only and opts.action=="controls" and opts.output:
        p.error("write the combined CSV after running all controls")
    if opts.action=="recheck":
        if opts.output.exists():
            p.error("use a new output directory for repeatability results")
        verify.verify(opts.data)
        repeat.check(opts.data,opts.output,opts.scratch)
        repeat.check(opts.data,opts.output)
    elif opts.action=="controls":
        controls.run(opts.paper.resolve(),opts.scratch.resolve(),opts.only)
        if opts.output:
            collect.write(opts.output, (controls.inspect(opts.scratch/name,name) for name in controls.CHECKS))
    elif opts.action=="run":
        trials.run(opts.paper.resolve(),opts.scratch.resolve(),opts.only)
    elif opts.action=="collect":
        collect.process(opts.scratch,opts.scratch/"verified",opts.only)
    elif opts.action=="archive":
        verify.pack(opts.scratch,opts.data)
        tracks.build(opts.scratch,opts.data,extend=timeline.include_changes)
        evidence.check(opts.data,build=True)
        contacts.check(opts.data,opts.scratch)
        verify.verify(opts.data)
    else:
        verify.verify(opts.data)
        evidence.check(opts.data)
        contacts.check(opts.data)
        if opts.data.resolve()==HERE/"data":
            pilots.audit(HERE/"pilots")
            check_controls()
            first_turn.check(HERE)
            repeat.check(opts.data,HERE/"repeats")
            approaches.check(HERE)
        if opts.action=="report":
            data=report.load(opts.data)
            timeline.attach(data,opts.data)
            if opts.fresh:
                timeline.subset(data)
            report.render(data,opts.output,versions=trials.VERSIONS,customize=timeline.install)
            if opts.guide:
                guide.render(opts.data,HERE/"repeats",opts.guide,opts.output)


if __name__=="__main__":
    main()
