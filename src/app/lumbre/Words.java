package app.lumbre;

import java.text.Normalizer;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;

import static java.nio.charset.StandardCharsets.UTF_8;

/**
 * Four words that a person keeps outside their phone. With them they can prove who they are from any other phone, also from far away,
 * where a voice or a face on a screen proves nothing. The family keeps only what comes out of a slow calculation, never the words.
 */
final class Words {
    static final int COUNT = 4, MOST = 512; // 36 bits: hopeless to guess in the five tries that a QR allows
    private static final int SLOW = 200_000;

    static String[] list(String language) {
        return ("es".equals(language) ? ES : EN).split(" ");
    }

    /** Four different words, by pure chance: what people choose themselves can be guessed. */
    static String pick(String language) {
        String[] all = list(language);
        Set<String> out = new LinkedHashSet<>();
        while (out.size() < COUNT) out.add(all[Keys.RANDOM.nextInt(all.length)]);
        return String.join(" ", out);
    }

    /** As somebody may type them: capitals, accents, commas and spaces do not matter. Null if there are not four. */
    static String clean(String typed) {
        String s = Normalizer.normalize(typed, Normalizer.Form.NFD).replaceAll("\\p{M}", "").toLowerCase(Locale.ROOT).replaceAll("[^a-z]+", " ").trim();
        return s.split(" ").length == COUNT ? s : null;
    }

    /** Takes about a second on purpose. Different for each person, even with the same words. */
    static byte[] key(String clean, int person) {
        try {
            return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
                    .generateSecret(new PBEKeySpec(clean.toCharArray(), ("lumbre words " + person).getBytes(UTF_8), SLOW, 256)).getEncoded();
        } catch (java.security.GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    private static final String ES = "abeja abrigo aceite acero actor agua aguja aire ajedrez ajo alambre alba album aldea alfombra algodon alga "
            + "aliento alma almeja almendra altar alumno amapola amigo ancla anillo antena apio arado arbol arcilla arco "
            + "ardilla arena armario arroz artista asiento astro atun autobus avena avion azafran azucar azul balanza "
            + "balcon bambu banco bandera barba barco barro barril baston batido bebida bellota beso bigote bizcocho blusa "
            + "boca boina bola bosque bota bote botella boton brazo brisa brocha broma bronce brujula bufanda buho burbuja "
            + "burro buzon cabra cacao cadena cafe caja caldo calle camello camino camisa campana canasta canela cangrejo "
            + "canoa caracol carbon carpa carreta carta casa cascada cebolla cedro ceniza cepillo cereza cerro cesta "
            + "chaleco charco chispa choza cielo ciervo cigarra cinta ciruela ciudad clavel clavo cobre cocina coco codo "
            + "cohete cojin colina collar columna cometa copa corcho cordero corona cortina cosecha costa cristal cuaderno "
            + "cuadro cubo cuello cuento cuerda cueva dado danza dedo delfin desierto diario dibujo diente disco domingo "
            + "dragon ducha dulce duna eclipse edredon elefante encina enero ensalada erizo escalera escoba escudo espejo "
            + "espiga esponja espuma estatua estrella estufa fabrica faisan falda farol feria fideo fiesta flauta flecha "
            + "flor foca fogata frijol fruta fuego fuente furgon gafas gaita gallina galleta gamba ganso garaje gato "
            + "gaviota gemelo gigante girasol globo golondrina goma gorila gorra gota granja grillo grua guante gusano "
            + "hacha hada halcon hamaca harina hebilla helado helecho herradura hielo hierba hierro hilo hoja hongo horno "
            + "hotel huerta hueso huevo humo iglesia iguana iman invierno isla jabon jamon jardin jarra jaula jazmin jirafa "
            + "joya judia juego jueves jugo juguete jungla koala lago lagarto lampara lana lanza lapiz laurel lavanda lazo "
            + "leche lechuga lengua lenteja leon lienzo lima limon lince linterna lirio llama llave lluvia lobo loro luna "
            + "lunes lupa madera maiz manga manta manzana mapa mar marco marea margarita mariposa marmol martillo martes "
            + "mascara mazorca medalla menta mercado mesa metal miel mimbre mirlo mochila molino moneda mono montura mora "
            + "mosaico moto mueble muelle mundo mural museo musgo nabo naipe naranja nariz nave neblina nevera nido niebla "
            + "nieve noche nogal noria nota nube nuez oasis oboe obrero oceano octubre oliva olla onda opera oro orquesta "
            + "ortiga oruga oso ostra oveja pala palacio paloma pan panal pandero pantera papel paquete paraguas pasillo "
            + "pasta patata patio pato payaso pecera peine pelota pera percha perla pescado piano picnic piedra pimiento "
            + "pincel pino pinza pirata pizarra planeta plata playa polen pomada pomelo pozo prado primo puente puerto "
            + "pulpo pupitre queso quilla rabano radio rama rana raqueta raton rayo receta red regalo regla reloj remo reno "
            + "rio risa rodilla romero ropa rosa rubi rueda sabado sal salmon salsa sandia sapo sarten sauce selva semilla "
            + "sendero seta sierra silbato silla sirena sofa sol sombra sombrero sopa sotano tabla taller tambor tango "
            + "tapiz tarta taza techo tejado tejon telar telefono templo tenedor tesoro tienda tierra tigre tijera timbre "
            + "tinta tiza toalla tomate tomillo topo torre tortuga trebol tren trigo trineo trompeta tronco trucha tulipan "
            + "tunel turron uva vaca vagon vainilla vaso vela velero venado ventana verano verja vestido viento violin "
            + "volcan yate yegua yema yogur zafiro zanja zapato zorro zumo";

    private static final String EN = "acorn acrobat airport album alley almond amber anchor angel ankle antler apple apron archer arrow artist "
            + "atlas attic autumn avocado badge badger bagel baker balcony ballet balloon bamboo banana banjo barley barn "
            + "barrel basil basket beach beacon beaver bedroom beetle bell bench berry bicycle bishop blanket blossom "
            + "bonfire book boot bottle bowl bracelet branch bread breeze brick bridge broom brush bubble buffalo bugle "
            + "butter button cabbage cabin cactus cake camel camera candle candy canoe captain caravan carpet carrot castle "
            + "cattle cave cedar cello cereal chair chalk cheese cherry chess chicken chimney circus clay cliff clock "
            + "clover coal coast cobweb coconut coffee comet compass cookie copper coral corn cotton cousin cowboy crab "
            + "cradle crane crater crayon cricket crown crystal cuckoo cucumber cushion daisy dancer desert diamond dinner "
            + "doctor dolphin domino donkey doorbell dragon drawer dream drum duck dune eagle earth easel echo eclipse "
            + "eggplant elbow elephant elm emerald engine evening falcon farmer feather fence fern ferry fiddle finger "
            + "firefly fishing flag flame flute forest fork fossil fountain fox freckle frog garage garden garlic gate "
            + "gecko ghost giant ginger giraffe glacier glove goose gorilla granite grape grass gravel guitar hammer "
            + "hammock harbor harp hatch hawk hazel hedge helmet heron hiccup honey hood horizon horse hotel igloo iguana "
            + "iron island ivory ivy jacket jaguar jam jar jasmine jelly jewel jigsaw jungle kayak kettle keyhole kitchen "
            + "kite kitten koala ladder lagoon lake lantern laundry lava lavender leaf lemon leopard letter library lily "
            + "lion lizard llama lobster locket magnet mango marble market meadow melon mermaid meteor milk mirror mitten "
            + "monkey moon moose morning mosaic moss mountain muffin museum mushroom mustard napkin necklace needle nest "
            + "noodle nutmeg oak oasis ocean octopus olive onion orange orchard orchid otter oven owl oyster paddle painter "
            + "palace pancake panda panther paper parrot parsley pastry peach peacock peanut pebble pencil penguin pepper "
            + "piano pickle pigeon pillow pilot pine pirate pizza planet plum poem pond pony popcorn poppy porridge "
            + "postcard potato prairie pudding puddle pumpkin puppet puzzle pyramid quail quarry quartz queen quilt rabbit "
            + "raccoon radio radish railway rainbow raisin ranch raven recipe ribbon river robin robot rocket rooster ruby "
            + "rudder saddle sailor salad salmon sandal saucer scarf school scooter seagull seesaw shadow shark sheep shell "
            + "shovel silver skate sketch sled slipper snail snow soap sofa soup sparrow spider spinach spoon spring squash "
            + "squid squirrel stable statue stone storm stove strawberry sugar summer sunset swallow swan sweater swing "
            + "table tadpole tailor tambourine teacup teapot temple tent theater thimble thistle thunder tiger timber toast "
            + "tomato tortoise tower tractor train treasure tree triangle trumpet tulip tunnel turkey turnip twig umbrella "
            + "unicorn valley vanilla velvet village vine violet violin volcano wagon waffle walnut walrus water waterfall "
            + "weasel wedding whale wheat wheel whisper whistle willow window winter wolf wood wool yarn yogurt zebra "
            + "zipper almanac antelope apricot bakery ballad barrow bridle bronze cabinet canary cherub cinema citrus cloak "
            + "cobbler coin compost cottage coyote curry custard dove easter feast flannel flask flour flower gazelle gravy "
            + "grove hamster haystack jackal kiosk kiwi lilac lobby lodge lumber magpie marigold nectar opal pansy parsnip "
            + "peony pinecone plaza pretzel puffin saffron sapphire satchel";
}
