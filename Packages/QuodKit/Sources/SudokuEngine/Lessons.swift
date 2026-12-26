/// A position for practising one technique: a board from a real puzzle where the technique works in
/// exactly one place.
public struct Lesson: Identifiable, Sendable, Equatable {
    public var technique: Technique
    /// 0-based, easiest to read first.
    public var index: Int
    public var board: [Int]
    /// What the board's digits leave open, as pencil marks.
    public var candidates: [UInt16]
    /// The step to find, with its full explanation.
    public var step: Step

    public var id: String { "\(technique.rawValue):\(index)" }

    /// The cells to tap: the pattern, or the one cell a single fills.
    public var answer: Set<Int> {
        if let placement = step.placement { return [placement.cell] }
        return Set(step.patternCells)
    }
}

public enum Lessons {
    /// Every technique's positions, in order.
    public static func lessons(_ technique: Technique) -> [Lesson] {
        (boards[technique] ?? []).enumerated().compactMap { index, text in
            let board = text.compactMap(\.wholeNumberValue)
            guard let candidates = Grader.candidates(board) else { return nil }
            var values = board, marks = candidates
            guard let step = Grader.apply(technique, values: &values, candidates: &marks) else { return nil }
            return Lesson(technique: technique, index: index, board: board, candidates: candidates, step: step)
        }
    }

    public static let perTechnique = 6

    /// Found by playing generated puzzles through and keeping the positions with one instance of the
    /// technique, however the rows, columns and digits are reordered (LessonTests checks it again).
    private static let boards: [Technique: [String]] = [
        .nakedSingle: [
            "085100200091027583020085941014276058850001020270850104062538410538014602140062835",
            "390002051007501903145093000034920165009005008510000090973256814652004739481309526",
            "368095047900704308247830000403900002072040619600007403120470806806012004734600000",
            "405308160003016045617504203006002018204801506178650000002165030061000800009007601",
            "238750010164208705975060080302000000001302500709040300010800957003900106097016000",
            "810502704000076310060001025040368100000915000900724000030189000070643000198257006",
        ],
        .hiddenSingle: [
            "060207980098063527702890600680700209921386475007029806279618354816534792005972168",
            "000758000785129346192346758000487500070591060009263080647815900923674815000932674",
            "080216000162730980307908261005820610208601009716593842800462100071380026620100098",
            "208705003759130028040280570090023857587010362032508000074301285000002790020007036",
            "789040201021900006046102090970000012130090064650000980013789605097005000065320009",
            "430902000090561003050403009300208006506307800900106030105734000209615370003829100",
        ],
        .nakedPair: [
            "058019342091420856024800719917342685586971234243000971179204560865190420432060190",
            "627531894531000276489627315000876152876215943215394768750103609100060507068750401",
            "690058473740690185580004296069805730058030960374069850437926518926581347815000629",
            "000010870897524316061008420928145637010030982673289541780402153100800294040051768",
            "097400032500328970032709405650832107203970500700506203405283709320197054970600320",
            "308001600150060403620030100702483905800159702905276308400000076006300091090600834",
        ],
        .hiddenPair: [
            "978542030631987524524613978193800002462039800857026093216398000745261389389000200",
            "400600532035740096060053074006530748840000305503480901352874619784961253691325487",
            "360098020020635490009072306201563049090217600650849102002356904036984210940721063",
            "430817600206003170071260030568329417714586003392741800020130780103678000007002301",
            "050900002098020051020050409705090306062705894809000507206571940571049260900206175",
            "618900402795240006423001097000300080186090203030000000000800970800059320009402068",
        ],
        .pointing: [
            "287630054693005000451270306365184020729356841148792563812060035976503018534000600",
            "071903546903564701645107309030645078450871032700239054564718293300406810000302460",
            "408095103905063480030048095059316048301874509084529310592631874840950031003480950",
            "973800020180020370420703810730580460850000037264370080397158040518246793642937158",
            "401306800360708104078415630082541903003872400004639280036287540807054306040063708",
            "000503000470126053053407001002058009004612500500049200621835794385974002040261005",
        ],
        .claiming: [
            "024867150867000042051240768190024087432780090780900420243678010678195234519432876",
            "023080790068007203974532618316879002897425136452300987689750320231008070745203860",
            "040123050132985647958764001005641090014239570290857410009570104500410080421398765",
            "431086050957041086268905400602007040304608005509104600826009134795413060143862597",
            "286070319193682574574900628000009800009806400028700901005390286862040093930268045",
            "006004010310056400200300600625437198030000006891625734080169040002783061160542000",
        ],
        .nakedTriple: [
            "000324618816795234432168000120607503300001060068003001641879300987532146253416009",
            "041070869068014257027608143689001725413000986275869314702086001806100002104005608",
            "007354609530691002000827305153976004796248531400513967000789003300165098000432106",
            "641932587390750001705014093007001009006293708900075106570140902004329075209507014",
            "430902000890561003650403009304208006506307800908106030105734000209615370703829100",
            "903600081006800093040309267700400059030000040400000020184593672007048905000706804",
        ],
        .hiddenTriple: [
            "203091005065302010100504023731009562652137000004256371527913000000725130319008257",
            "091802500500169782028054619217548000036020450005000270059210807002480005000005020",
            "103050047005040003008023590001509704007201050956407000012005000800012005560000132",
            "306804902000190030200006040074000003000708000100000780040200005020035000605407109",
            "302065004010320008000000203020000400504000007068000021207000100900078040600010782",
            "067100002000070503530080000000005009800407005100900040000090076209040000600000200",
        ],
        .xWing: [
            "900417568471080923568932471890024150040100890157869342014008639085090214609041785",
            "476130905138900000952076103245617839890200001610090250781329500564781392329564718",
            "078000024059040870014087530420876090930402768867030240593124687142768050786395412",
            "783914050526873914000256873230480001060320480847691325302108500650732108008509030",
            "004758000785003402630200587478536129000000365563912874392000058856320041147005200",
            "357006002486120050219507604031005009045000000928300506172650490890012065560900201",
        ],
        .yWing: [
            "781540060320080040490030800632178459078904020049203008263817594954326187817495236",
            "719546020328719645546008917974052130831900050652000079263000594495003781187495060",
            "385179462179264583264385000040703006691842357703601048000930600937416825016520030",
            "071430000234589060098170043710043800985617324340058070160024009859761432420095610",
            "168475329923100457040239618092810574810500290050900180080704930239600740470390860",
            "640509310050130604100640500895713246010264985264900100406800701500371460071406850",
        ],
        .swordfish: [
            "069013782300070659070900030123897465798000213645321978000759300957034000030100597",
            "478000563003007912912356478007180096090700041800009350700000625100500700020000089",
            "000070820000280001628500790573060142000000000240700600435697218800354900000020000",
            "106354080030090010000201003500000060040030090017000008204083000060040030090617400",
            "062009708070002004004058000003000005000000002700000400000190500401500063807300940",
            "000309270090000008050160349000753080000000000026090000300027000200900030069500000",
        ],
    ]
}

public extension Technique {
    /// "a hidden pair", "an X-Wing": for the middle of a sentence.
    var inSentence: String {
        switch self {
        case .xWing: "an X-Wing"
        case .yWing: "a Y-Wing"
        case .pointing: "a pointing pair"
        default: "a \(title.lowercased())"
        }
    }

    /// Why it works, for someone meeting it.
    var explanation: String {
        switch self {
        case .nakedSingle:
            "When a cell’s row, column and box already hold eight different digits between them, the ninth is all that’s left. Look where the grid is crowded."
        case .hiddenSingle:
            "Every row, column and box needs each digit once. When a digit is blocked from all but one open cell of one of them, that cell takes it, whatever else might have fit there."
        case .nakedPair:
            "Two cells of a row, column or box that can only be the same two digits will use up both. Nobody knows which way round yet, but the rest of that house can drop them."
        case .hiddenPair:
            "When two digits fit in only the same two cells of a row, column or box, those cells are spoken for. Any other note in them can go."
        case .pointing:
            "If all of a digit’s places in a box lie on one line, the box will put it somewhere on that line. So the rest of the line, outside the box, can’t have it."
        case .claiming:
            "Pointing, the other way round. If all of a digit’s places in a row or column lie in one box, the line claims it there, and the rest of the box can drop it."
        case .nakedTriple:
            "Three cells of a row, column or box with only three digits between them will use up all three, even when no cell shows the full set. The rest of that house can drop them."
        case .hiddenTriple:
            "Three digits that fit in only the same three cells of a row, column or box own those cells. Every other note in them can go."
        case .xWing:
            "Follow one digit. If two rows each have just two places for it, in the same two columns, it must take opposite corners of the rectangle. Those columns can drop it everywhere else. Columns and rows can trade places."
        case .yWing:
            "A pivot with two notes sees two wings, each sharing one of them and holding the same third digit. Whichever way the pivot goes, one wing becomes that third digit, so a cell that sees both wings can’t."
        case .swordfish:
            "An X-Wing with one more line. If a digit’s places in three rows all fall in the same three columns, those columns can drop it everywhere else. Columns and rows can trade places."
        }
    }

    /// What to look for in one of its lessons, given how many cells the pattern has.
    func task(cells: Int) -> String {
        switch self {
        case .nakedSingle: "One cell has a single digit left to it. Tap that cell."
        case .hiddenSingle: "One cell is the only home a digit has left. Tap that cell."
        case .nakedPair: "Two cells of one house hold the same two notes and nothing else. Tap both."
        case .hiddenPair: "Two digits fit in only the same two cells of a house. Tap both cells."
        case .pointing: "In one box, a digit’s notes all lie on one line. Tap those \(cells) cells."
        case .claiming: "Along one line, a digit’s notes all lie in one box. Tap those \(cells) cells."
        case .nakedTriple: "Three cells of a house have only three digits between them. Tap all three."
        case .hiddenTriple: "Three digits fit in only the same three cells of a house. Tap all three."
        case .xWing: "One digit, two lines, the same two places on each. Tap the four corners."
        case .yWing: "A pivot and the two wings it sees. Tap all three."
        case .swordfish: "One digit, three lines, the same three places. Tap its \(cells) cells."
        }
    }
}
