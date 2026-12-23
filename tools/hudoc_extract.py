"""Turn the text of an ECtHR judgment into a LegalBAF case, by rules only (no language model).

Facts and submissions are copied word for word from the judgment's own sections, so nothing the
Court wrote in its assessment can reach them. A judgment whose sections are not clearly marked is
rejected (Rejected) rather than guessed at.
"""
import re


class Rejected(Exception):
    pass


NUM = re.compile(r"^(\d{1,3})\s*\.?\s+(?=\S)")
APOS = str.maketrans({"’": "'", "‘": "'", "\u00a0": " ", "‑": "-", "\u00ad": None, "\u200b": None})

FACTS_START = re.compile(r"^(AS TO )?THE FACTS$|^FACTS$", re.I)
LAW_START = re.compile(r"^(AS TO )?THE LAW$|^LAW$", re.I)
OPERATIVE = re.compile(r"^FOR THESE REASONS", re.I)
FACTS_END = re.compile(
    r"^(?:[IVX]+\.?\s+|[A-Z]\.\s+|\d\.?\s+)?(?:THE )?(?:SUMMARY OF )?(?:OTHER )?(?:RELEVANT|PERTINENT|DOMESTIC LAW|"
    r"APPLICABLE|INTERNATIONAL|COMPARATIVE|EUROPEAN|COUNCIL OF EUROPE|PROCEEDINGS BEFORE THE COMMISSION|"
    r"LEGAL FRAMEWORK|LAW AND PRACTICE)\b", re.I)
HEAD_PREFIX = re.compile(r"^(?:[IVX]+\s*\.|[A-Za-z]\s*\.|\d\s*\.?|\([a-zα-ω]+\)|[-–])\s+")
ART10_HEAD = re.compile(r"\bARTICLE 10\b")
TOP_HEAD = re.compile(r"^[IVX]+\s*\.\s+\S")
SUB_HEAD = re.compile(
    r"^(?:the )?(?:parties'? |parties' |applicants?'s? |government's )?(?:written |oral )?"
    r"(?:submissions?|arguments|observations|contentions)(?: (?:of|by) the (?:parties|applicants?|government))?"
    r"(?: (?:before|to|submitted to|made to|presented to) the (?:court|chamber|grand chamber))?$|^arguments of the parties$|^the parties$", re.I)
APP_HEAD = re.compile(r"^the applicants?(?: (?:company|companies|associations?|organisations?|party|newspaper))?"
                      r"(?:'s?)?(?: (?:submissions|arguments|observations))?$|"
                      r"^(?:submissions|arguments) (?:of|by) the applicants?$", re.I)
GOV_HEAD = re.compile(r"^the (?:respondent )?government(?:'s?)?(?: (?:submissions|arguments|observations))?$|"
                      r"^(?:submissions|arguments) (?:of|by) the government$", re.I)
THIRD_HEAD = re.compile(r"\b(third[- ]party|third parties|interven|commission|chamber)", re.I)
COURT_HEAD = re.compile(r"\bcourt's (?:assessment|conclusion|findings?|appreciation)|assessment (?:of|by) the court|"
                        r"general principles|chamber judgment|chamber's", re.I)

_PARTY = (r"(?:(?P<a>applicants?(?: (?:compan(?:y|ies)|associations?|organisations?|party|newspapers?|foundation|union))?)|"
          r"(?P<g>government))")
_SAID = (r"(?:submitted|argued|maintained|contended|claimed|stressed|considered|asserted|alleged|complained|pointed|stated|"
         r"emphasi[sz]ed|noted|disputed|contested|agreed|conceded|accepted|referred|relied|added|reiterated|observed|"
         r"insisted|acknowledged|admitted|disagreed|replied|rejoined|responded|concluded|underlined|highlighted|averred|"
         r"denied|objected|explained|recalled|challenged|criticised|held|believed|opined|suggested|affirmed|declared|"
         r"endorsed|expressed|contrasted|left|took the view|raised|advanced|drew|found|started|shared|rejected|limited|"
         r"inferred|deduced|cited|invoked|compared|attached|saw|repeated|did not (?:dispute|contest|question|deny|agree|share|"
         r"consider|see|accept)|(?:was|were) (?:further |also )?(?:of the|convinced|satisfied)|went on)")
# Who a paragraph reports, from its first sentence: "..., the Government submitted", "In the applicant's view".
# "The applicant had failed to ..." names the applicant but does not say who is speaking.
SPEAKS = re.compile(
    r"(?P<sub>\b(?:in so far as|as|what|that|which|while|whereas|although|though|when|if|since|because|whether|and|where) )?"
    r"\b(?:the|both|all|two) (?:(?:first|second|third|fourth|fifth|other|two|three|respondent|remaining)(?: and \w+)? )*" + _PARTY +
    r"(?:,[^.,]{1,90},| [Mm]rs? \S+,?| themselves| himself| herself)?(?: (?:\w+ly|also|then|first|further|next|thus|lastly|again|"
    r"therefore|moreover|only|in particular|at the outset|in turn))* " + _SAID + r"\b", re.I)
VIEW_OF = re.compile(
    r"(?:\b(?:in|according to|on behalf of)|^for) (?:the |both )?(?:(?:first|second|respondent) )*" + _PARTY +
    r"(?:'s?)? ?(?:(?:view|opinion|submission|contention|eyes)s?\b|,|$|the )", re.I)
OPENS = re.compile(r"^the (?:respondent )?" + _PARTY + r"(?:'s? (?:submissions|arguments|observations|position)|"
                   r"(?: \w+ly| also| further)* (?!need|indeed)\w+ed\b)", re.I)
THIRD_PARA = re.compile(r"^(?:the )?(?:third[- ]party|third parties|interven|commission\b)|"
                        r"^(?!the (?:applicant|(?:respondent )?government))[^.]{3,80} submitted (?:observations|comments) on\b|"
                        r"^[^.]{0,80}\b(?:under Article 36|as a third party|third-party (?:comments|submissions))", re.I)
FIRST_SENTENCE = re.compile(r"^.*?[a-z\d)\]\"”']{2}\.(?=\s+[A-Z\"“]|$)", re.S)


def speaker(text):
    """'a', 'g' or 'x' (a third party) when the paragraph says who is speaking, else None."""
    if THIRD_PARA.search(text):
        return "x"
    first = FIRST_SENTENCE.match(text)
    first = first.group(0) if first else text
    opening = OPENS.match(first)
    if opening:
        return "a" if opening.group("a") else "g"
    found = [m for m in SPEAKS.finditer(first) if not m.group("sub")] + list(VIEW_OF.finditer(first))
    if not found:
        return None
    m = min(found, key=lambda m: m.start())
    return "a" if m.group("a") else "g"


# The Strasbourg Court speaking. "The court" in lower case is a domestic court.
COURT_VOICE = re.compile(
    r"\b(?:The|the) Court (?:\w+ly )?(?:also |further |therefore |thus |first |accordingly )?"
    r"(?:notes|considers|observes|reiterates|recalls|finds|holds|concludes|agrees|accepts|points out|is of the|is not|"
    r"is satisfied|cannot|does not|must|will|sees|takes|has (?:held|already|previously|consistently|recently)|"
    r"would|emphasises|stresses|is therefore|attaches|shares)\b|In the Court's (?:view|opinion|assessment)")
VERDICT = re.compile(r"\b(?:there has|has) (?:accordingly |therefore |thus |consequently )?(?:also )?been "
                     r"(?:a|no) (?:violation|breach) of Article 10", re.I)
XREF = re.compile(r"\s*\((?:see|compare|cf\.?)?\s*(?:also )?(?:paragraphs?|§§?|points?)\s+[^()]*?(?:above|below)[^()]*\)", re.I)


def norm(line):
    return re.sub(r"\s+", " ", line.translate(APOS)).strip()


def heading(line):
    """The heading's words without its number, or None when the line is ordinary text."""
    if len(line) > 160 or line.endswith((";", ":", ",")):
        return None
    bare = HEAD_PREFIX.sub("", line)
    if bare == line and not (line.isupper() or len(line) < 70):
        return None
    if bare.endswith(".") or (bare == line and bare[:1] in "\"“'("):
        return None
    return bare.strip()


def read_lines(text):
    """The text's lines, with a sentence that HUDOC broke over two lines joined again."""
    lines = []
    for line in (norm(x) for x in text.split("\n")):
        if not line:
            continue
        if lines and re.match(r"(?:[a-z]\w*(?:'s?)?|nos?\.) ", line) and re.search(r"[\w,]$", lines[-1]) and len(lines[-1]) > 60:
            lines[-1] += " " + line
        else:
            lines.append(line)
    return lines


def tidy(text):
    text = XREF.sub("", text)
    return re.sub(r"\s+([.,;:])", r"\1", re.sub(r"\s+", " ", text)).strip()


def find(lines, pattern, start=0):
    for i in range(start, len(lines)):
        if pattern.search(lines[i]):
            return i
    return -1


# Who represented whom, and the sentence that introduces the facts: not facts of the case.
FORMAL = re.compile(r"^(?:The (?:applicants?|(?:Russian |Turkish |respondent )?Government)\b[^.]{0,120}? (?:was|were) "
                    r"(?:initially |also )?represented|The facts of the case,? (?:as|may))", re.I)
# An earlier round of the same dispute in Strasbourg gives the answer away.
EARLIER_ROUND = re.compile(
    r"Chamber of the (?:Court|former)|declared the application|the Court's (?:finding of a|judgment of)|"
    r"(?:application|complaint) (?:with|to|before) the (?:European )?Court\b(?! of (?!Human))|"
    r"judgment of [^.]{0,60}? the (?:European )?Court (?:of Human Rights )?(?:held|found)|"
    r"(?:European Court of Human Rights|ECtHR) (?:held|found|ruled|delivered|gave)")
EARLIER_CHAMBER = re.compile(r"(?<!Grand )\bChamber(?:'s)? (?:judgment|had|judges|found|in its|considered|conclu)|"
                             r"\bthe Chamber\b(?! of (?:Deputies|Commerce))")


def unquoted(text):
    """The text without its quotations: a quoted "the Court" is usually a domestic court."""
    return re.sub(r"[“\"][^”\"]*[”\"]", " ", text)


def facts(lines):
    start, law = find(lines, FACTS_START), find(lines, LAW_START)
    if start < 0 or law < start:
        raise Rejected("no clearly marked facts section")
    out = []
    for i in range(start + 1, law):
        line = lines[i]
        head = heading(line)
        if head is not None and FACTS_END.search(line) and out:
            break
        if head is not None and (HEAD_PREFIX.match(line) or line.isupper()):
            continue
        text = tidy(NUM.sub("", line).lstrip(". "))
        if text and not FORMAL.match(text):
            out.append(text)
    else:
        i = law
    kept = [p for p in out if not COURT_VOICE.search(unquoted(p)) and not VERDICT.search(p)]
    if len(out) - len(kept) > 2:
        raise Rejected("facts quote the Strasbourg Court")
    if any(EARLIER_ROUND.search(unquoted(p)) for p in kept):
        raise Rejected("facts recount an earlier Strasbourg ruling")
    return "\n\n".join(kept)


TOP_HEAD_ANY = re.compile(r"^[IVX]+\s*\.\s+\S", re.I)
WITH_ARTICLE_10 = re.compile(r"\bARTICLES? [^.;]{0,60}\b10\b")
ALLEGED = re.compile(r"^(?:[A-Z]\. The )?alleged violations? of Article", re.I)
ANY_ARTICLE = re.compile(r"\bArticles? \d", re.I)
OTHER_ARTICLE = re.compile(r"^(?:[A-Z]\s*\.\s*)?Articles? (?!10\b)\d+(?: §+ ?\d+)?(?: of the Convention)?$", re.I)


def names_article_10(line):
    """A heading of an alleged violation of Article 10, alone or with other Articles."""
    up = line.upper()
    return bool(len(up) < 220 and re.search(r"VIOLATION|BREACH|COMPLAINT", up) and WITH_ARTICLE_10.search(up)
                and (line.isupper() or TOP_HEAD_ANY.match(line) or ALLEGED.match(line)) and not NUM.match(line))


def shares_heading(lines):
    """True when Article 10 is only ever named in a heading together with other Articles."""
    named = [line.upper() for line in lines[find(lines, LAW_START) + 1:] if names_article_10(line)]
    return bool(named) and all("ARTICLES" in line for line in named)


def shared_section(law):
    """Article 10 under a heading it shares with other Articles, or one numbered in lower case ("ii.").

    Used only when no heading names Article 10 alone. If the shared part has its own "Article 10"
    sub-heading, the section is what follows it, up to the next Article.
    """
    start = next((i for i, line in enumerate(law) if names_article_10(line)), None)
    if start is None:
        if any(ANY_ARTICLE.search(line) for line in law if heading(line)):
            raise Rejected("no Article 10 heading")
        return law  # one complaint only, so the judgment gives it no heading
    letter = re.match(r"^([A-Z])\. The alleged", law[start])
    if letter:
        after = re.compile(rf"^{chr(ord(letter.group(1)) + 1)}\. |^[IVX]+\. ")
        return law[start:next((j for j in range(start + 1, len(law)) if after.match(law[j]) and heading(law[j])), len(law))]
    end = next((j for j in range(start + 1, len(law)) if len(law[j]) < 220 and TOP_HEAD_ANY.match(law[j])
                and re.search(r"ARTICLE|APPLICATION OF", law[j].upper()) and heading(law[j])), len(law))
    section = law[start:end]
    own = next((i for i, line in enumerate(section) if i and re.match(r"^(?:[A-Z]\s*\.\s*)?Article 10$", line)), None)
    if own is None:
        return section
    stop = next((j for j in range(own + 1, len(section)) if OTHER_ARTICLE.match(section[j])), len(section))
    return section[own:stop]


def art10_section(lines):
    law = find(lines, LAW_START)
    end = find(lines, OPERATIVE, law)
    if law < 0 or end < 0:
        raise Rejected("no law section or operative part")
    start = -1
    for i in range(law + 1, end):
        up = lines[i].upper()
        if len(up) < 220 and "ARTICLE 10" in up and re.search(r"VIOLATION|BREACH|COMPLAINT", up) \
                and (lines[i].isupper() or TOP_HEAD.match(lines[i])) and not NUM.match(lines[i]):
            start = i
            break
    if start < 0:
        return shared_section(lines[law + 1:end])
    for j in range(start + 1, end):
        if TOP_HEAD.match(lines[j]) and lines[j].upper() == lines[j] and len(lines[j]) < 220:
            return lines[start:j]
    return lines[start:end]


SENT = re.compile(r"(?<=[a-z0-9)\]\"”'%])(?<!\bno)(?<!\bv)(?<!\bMr)(?<!\bMrs)(?<!\bMs)(?<!\bDr)(?<!\bnos)(?<!\bcf)"
                  r"(?<!\bSt)(?<!\bpp)(?<!\bp)(?<!\bpara)(?<!\bparas)(?<!\bArt)\.(?:[\"”'])?\s+(?=[A-Z\"“])")


def split_arguments(paragraph, limit=450):
    """One argument per item: whole sentences, grouped up to about `limit` characters."""
    pieces, last = [], 0
    for m in SENT.finditer(paragraph):
        pieces.append(paragraph[last:m.end()].strip())
        last = m.end()
    pieces.append(paragraph[last:].strip())
    out = []
    for p in pieces:
        if out and len(out[-1]) + len(p) + 1 <= limit:
            out[-1] += " " + p
        else:
            out.append(p)
    return out


BOILER = re.compile(r"^(?:the (?:applicants?|government) )(?:\w+ )?(?:contested|disputed|disagreed with|maintained|"
                    r"rejected|challenged) (?:that|this|those|these|the applicants?'s?|h(?:is|er)|their)? ?"
                    r"(?:arguments?|allegations?|views?|claims?|complaints?|submissions?)\.?$", re.I)


def submissions(section):
    """(applicant's paragraphs, Government's paragraphs) from the parties' submissions on Article 10, or None."""
    best = None
    i = 0
    while i < len(section):
        head = heading(section[i])
        if head and (SUB_HEAD.match(head) or APP_HEAD.match(head) or GOV_HEAD.match(head)):
            sides, stop = {"a": [], "g": []}, i
            side = "a" if APP_HEAD.match(head) else "g" if GOV_HEAD.match(head) else None
            fixed = side is not None
            for j in range(i + 1, len(section)):
                line = section[j]
                h = heading(line)
                stop = j
                if h:
                    if COURT_HEAD.search(h):
                        break
                    if APP_HEAD.match(h):
                        side, fixed = "a", True
                        continue
                    if GOV_HEAD.match(h):
                        side, fixed = "g", True
                        continue
                    if THIRD_HEAD.search(h):
                        side, fixed = "x", True
                        continue
                    if SUB_HEAD.match(h):
                        side, fixed = None, False
                        continue
                    if not HEAD_PREFIX.match(line) and len(h) < 60:
                        continue  # an unnumbered topic heading
                    if HEAD_PREFIX.match(line):
                        # An unknown sub-heading: a topic inside the submissions, or the end of them.
                        if not fixed:
                            break
                        continue
                text = tidy(NUM.sub("", line).lstrip(". "))
                if COURT_VOICE.match(text):
                    break
                # A heading settles the side; otherwise the last party said to speak keeps it. A third party
                # can follow the Government under the same heading.
                says = speaker(text)
                if says == "x" or (says and (not fixed or side == "x")):
                    side = says
                if side in sides and text and not BOILER.match(text):
                    sides[side].append(text)
            size = min(sum(map(len, sides["a"])), sum(map(len, sides["g"])))
            if best is None or size > best[0]:
                best = (size, sides)
            i = max(stop, i + 1)
        else:
            i += 1
    if best is None or best[0] == 0:
        return None
    return best[1]["a"], best[1]["g"]


def arguments(paragraphs):
    return [x for p in paragraphs for x in split_arguments(p) if not QUOTES_ARTICLE.search(x)]


QUOTES_ARTICLE = re.compile(r"\breads?,? (?:as follows|in so far as|as relevant|, )|\bprovides?(?: as follows)?:$|as follows:$|"
                            r"^\W*(?:\d\W+)?(?:Everyone has the right to freedom of expression\. This right|"
                            r"The exercise of these freedoms, since it carries)")
ADMISSIBILITY = re.compile(r"exhaust|domestic remed|six[- ]month|four[- ]month|inadmissible|admissib|manifestly ill|"
                           r"significant disadvantage|victim status|abuse of (?:the right|petition)|ratione", re.I)


def merits_paragraphs(section):
    """The parties' paragraphs on the merits, or on the whole complaint when the merits have no section of their own."""
    start = next((i for i, line in enumerate(section) if (heading(line) or "").lower() in ("merits", "the merits")), None)
    found = (submissions(section[start:]) if start is not None else None) or submissions(section)
    if found is None:
        raise Rejected("no marked section with both parties' submissions")
    return tuple([p for p in side if arguments([p])] for side in found)


def merits(section):
    """The same, as arguments: whole sentences in groups of up to about 450 characters."""
    found = tuple(arguments(side) for side in merits_paragraphs(section))
    if any(sum(bool(ADMISSIBILITY.search(x)) for x in side) * 2 >= max(len(side), 1) for side in found):
        raise Rejected("submissions mostly about admissibility")
    return found


def outcome(lines):
    """The operative part's ruling on Article 10, or None when it is not a single plain ruling."""
    start = find(lines, OPERATIVE)
    if start < 0:
        return None
    found = set()
    for line in lines[start + 1:]:
        if re.match(r"^Done in (?:English|French)", line):
            break
        for m in re.finditer(r"been (a |no )(?:violation|breach) of Article 10\b(?! ?§ ?\d* ?and)", line, re.I):
            found.add("violation" if m.group(1).lower() == "a " else "no_violation")
    return found.pop() if len(found) == 1 else None


def title_of(text, docname):
    """'Tammer v. Estonia' from the sentence 'In the case of Tammer v. Estonia,'; else HUDOC's own name."""
    m = re.search(r"^In the cases? of (.{5,150}? v\. .{3,60}?),?$", text, re.M)
    title = re.sub(r"\s*\[(?:\W*|Extracts)\]$", "", norm(m.group(1)) if m else re.sub(r"^CASE OF ", "", docname), flags=re.I)
    applicant, _, state = title.rpartition(" v. ")
    return f"{applicant.title()} v. {state.title()}" if applicant and re.match(r"[A-Z]{3}", state) else title


def extract(case_id, title, text, max_facts=40000, max_arguments=25):
    lines = read_lines(text)
    ruling = outcome(lines)
    if ruling is None:
        raise Rejected("operative part has no single Article 10 ruling")
    f = facts(lines)
    a, g = merits(art10_section(lines))
    joined = " ".join(a + g)
    if not 1500 <= len(f) <= max_facts:
        raise Rejected(f"facts shorter than 1,500 or longer than {max_facts:,} characters")
    if len(a) < 2 or len(g) < 2:
        raise Rejected("fewer than two arguments on a side")
    if max(len(a), len(g)) > max_arguments:
        raise Rejected(f"more than {max_arguments} arguments on a side")
    if any(x[:1].islower() for x in a + g):
        raise Rejected("an argument starts in the middle of a sentence")
    if EARLIER_CHAMBER.search(joined):
        raise Rejected("submissions discuss the earlier Chamber judgment")
    if COURT_VOICE.search(re.sub(r"\([^()]*\)", "", joined)):
        raise Rejected("submissions contain the Court's voice")
    return {"id": case_id, "title": title, "facts": f, "applicantSubmissions": a,
            "governmentSubmissions": g, "submissionsSectionFound": True, "outcome": ruling}
