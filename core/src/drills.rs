//! Exercises that need neither a fault history nor AI: a curated bank and conjugation drills.

#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct Drill {
    pub prompt: String,
    pub answer: String,
    pub hint: String,
}

const BANK_ES: &str = include_str!("../data/es/bank.tsv");
const BANK_EN: &str = include_str!("../data/en/bank.tsv");

const PERSONS_ES: [&str; 6] = ["yo", "tú", "él", "nosotros", "vosotros", "ellos"];

/// Tense name, then the endings of -ar, -er and -ir verbs.
const TENSES_ES: [(&str, [[&str; 6]; 3]); 3] = [
    ("présent", [
        ["o", "as", "a", "amos", "áis", "an"],
        ["o", "es", "e", "emos", "éis", "en"],
        ["o", "es", "e", "imos", "ís", "en"],
    ]),
    ("pretérito indefinido", [
        ["é", "aste", "ó", "amos", "asteis", "aron"],
        ["í", "iste", "ió", "imos", "isteis", "ieron"],
        ["í", "iste", "ió", "imos", "isteis", "ieron"],
    ]),
    ("imparfait", [
        ["aba", "abas", "aba", "ábamos", "abais", "aban"],
        ["ía", "ías", "ía", "íamos", "íais", "ían"],
        ["ía", "ías", "ía", "íamos", "íais", "ían"],
    ]),
];

const REGULAR_ES: [&str; 12] = [
    "hablar", "trabajar", "cocinar", "viajar", "comprar", "comer",
    "beber", "aprender", "vender", "vivir", "escribir", "subir",
];

/// Irregular verbs: present, preterite, imperfect.
const IRREGULAR_ES: [(&str, [[&str; 6]; 3]); 6] = [
    ("ser", [
        ["soy", "eres", "es", "somos", "sois", "son"],
        ["fui", "fuiste", "fue", "fuimos", "fuisteis", "fueron"],
        ["era", "eras", "era", "éramos", "erais", "eran"],
    ]),
    ("ir", [
        ["voy", "vas", "va", "vamos", "vais", "van"],
        ["fui", "fuiste", "fue", "fuimos", "fuisteis", "fueron"],
        ["iba", "ibas", "iba", "íbamos", "ibais", "iban"],
    ]),
    ("estar", [
        ["estoy", "estás", "está", "estamos", "estáis", "están"],
        ["estuve", "estuviste", "estuvo", "estuvimos", "estuvisteis", "estuvieron"],
        ["estaba", "estabas", "estaba", "estábamos", "estabais", "estaban"],
    ]),
    ("tener", [
        ["tengo", "tienes", "tiene", "tenemos", "tenéis", "tienen"],
        ["tuve", "tuviste", "tuvo", "tuvimos", "tuvisteis", "tuvieron"],
        ["tenía", "tenías", "tenía", "teníamos", "teníais", "tenían"],
    ]),
    ("hacer", [
        ["hago", "haces", "hace", "hacemos", "hacéis", "hacen"],
        ["hice", "hiciste", "hizo", "hicimos", "hicisteis", "hicieron"],
        ["hacía", "hacías", "hacía", "hacíamos", "hacíais", "hacían"],
    ]),
    ("poder", [
        ["puedo", "puedes", "puede", "podemos", "podéis", "pueden"],
        ["pude", "pudiste", "pudo", "pudimos", "pudisteis", "pudieron"],
        ["podía", "podías", "podía", "podíamos", "podíais", "podían"],
    ]),
];

/// Base, past simple, past participle.
const IRREGULAR_EN: [(&str, &str, &str); 20] = [
    ("be", "was", "been"), ("begin", "began", "begun"), ("break", "broke", "broken"),
    ("bring", "brought", "brought"), ("buy", "bought", "bought"), ("choose", "chose", "chosen"),
    ("come", "came", "come"), ("do", "did", "done"), ("drink", "drank", "drunk"),
    ("drive", "drove", "driven"), ("eat", "ate", "eaten"), ("go", "went", "gone"),
    ("know", "knew", "known"), ("see", "saw", "seen"), ("speak", "spoke", "spoken"),
    ("take", "took", "taken"), ("teach", "taught", "taught"), ("think", "thought", "thought"),
    ("wear", "wore", "worn"), ("write", "wrote", "written"),
];

fn drill(prompt: String, answer: &str, hint: &str) -> Drill {
    Drill { prompt, answer: answer.to_string(), hint: hint.to_string() }
}

/// Every conjugation drill of a language ("es" or "en"); empty for any other.
#[uniffi::export]
pub fn conjugation_drills(language: String) -> Vec<Drill> {
    let mut out = Vec::new();
    match language.as_str() {
        "es" => {
            for verb in REGULAR_ES {
                let (stem, ending) = verb.split_at(verb.len() - 2);
                let group = match ending {
                    "ar" => 0,
                    "er" => 1,
                    _ => 2,
                };
                for (tense, endings) in TENSES_ES {
                    for (p, person) in PERSONS_ES.iter().enumerate() {
                        let form = format!("{stem}{}", endings[group][p]);
                        out.push(drill(format!("{person} ___ ({verb}, {tense})"), &form, "verbe régulier"));
                    }
                }
            }
            for (verb, forms) in IRREGULAR_ES {
                for (t, (tense, _)) in TENSES_ES.iter().enumerate() {
                    for (p, person) in PERSONS_ES.iter().enumerate() {
                        out.push(drill(format!("{person} ___ ({verb}, {tense})"), forms[t][p], "verbe irrégulier"));
                    }
                }
            }
        }
        "en" => {
            for (base, past, participle) in IRREGULAR_EN {
                // "be" has two past forms, so only its participle is asked.
                if base != "be" {
                    out.push(drill(format!("Yesterday I ___ ({base})"), past, "past simple"));
                }
                out.push(drill(format!("I have ___ ({base})"), participle, "past participle"));
            }
        }
        _ => {}
    }
    out
}

/// The curated bank of a language: `prompt <TAB> answer <TAB> hint` per line.
#[uniffi::export]
pub fn bank_drills(language: String) -> Vec<Drill> {
    parse_bank(match language.as_str() {
        "es" => BANK_ES.to_string(),
        "en" => BANK_EN.to_string(),
        _ => String::new(),
    })
}

/// Parses a bank file. Lines without three fields or exactly one `___` are skipped.
#[uniffi::export]
pub fn parse_bank(data: String) -> Vec<Drill> {
    data.lines()
        .filter(|l| !l.trim().is_empty() && !l.starts_with('#'))
        .filter_map(|l| {
            let mut f = l.split('\t');
            let d = drill(f.next()?.trim().to_string(), f.next()?.trim(), f.next()?.trim());
            (d.prompt.matches("___").count() == 1 && !d.answer.is_empty()).then_some(d)
        })
        .collect()
}

#[cfg(test)]
mod tests {
    use super::*;

    fn answer(lang: &str, prompt: &str) -> String {
        conjugation_drills(lang.into()).into_iter().find(|d| d.prompt == prompt).unwrap().answer
    }

    #[test]
    fn conjugates() {
        assert_eq!(answer("es", "nosotros ___ (vivir, présent)"), "vivimos");
        assert_eq!(answer("es", "él ___ (comer, pretérito indefinido)"), "comió");
        assert_eq!(answer("es", "yo ___ (tener, pretérito indefinido)"), "tuve");
        assert_eq!(answer("en", "Yesterday I ___ (go)"), "went");
        assert!(conjugation_drills("de".into()).is_empty());
    }

    #[test]
    fn imported_bank_skips_bad_lines() {
        let data = "# c\nA ___ b\tx\th\nno blank\tx\th\nA ___\t\th\nshort ___\n";
        assert_eq!(parse_bank(data.into()).len(), 1);
    }

    #[test]
    fn bank_is_well_formed() {
        for (lang, data) in [("es", BANK_ES), ("en", BANK_EN)] {
            let drills = bank_drills(lang.into());
            let lines = data.lines().filter(|l| !l.trim().is_empty() && !l.starts_with('#')).count();
            assert_eq!(drills.len(), lines);
            assert!(drills.len() >= 20);
            assert!(drills.iter().all(|d| d.prompt.matches("___").count() == 1));
        }
    }
}
